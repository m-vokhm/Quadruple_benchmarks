package com.mvohm.quadruple.quadruple_benchmark;

import java.io.IOException;
import java.io.Reader;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.stream.Collectors;

import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;

/**
 * Compares two JMH result files ({@code -rf json}), e.g. a baseline version of Quadruple and a candidate one.
 *
 * <p>Usage: {@code java -cp target/benchmarks-<version>.jar com.mvohm.quadruple.quadruple_benchmark.CompareResults
 * <baseline.json> <candidate.json>}
 *
 * <p>For each benchmark (with each combination of parameters) present in both files, the time of each fork is taken
 * as the mean of its measurement iterations, and the versions are compared by the <b>medians over forks</b>:
 * a single fork in which the JIT happened to compile the code differently does not distort the median, as it does the mean.
 *
 * <p>Marks in the last column:
 * <ul>
 * <li>{@code SLOWER} / {@code faster} -- the difference exceeds {@value #THRESHOLD_PERCENT}%, and all the forks
 *     of one version are slower than all the forks of the other (the ranges over forks do not overlap);
 * <li>{@code ?} -- the difference of medians exceeds the threshold, but the ranges overlap:
 *     possibly a fork-to-fork variance; recheck this benchmark with more forks;
 * <li>{@code ALLOC} -- the allocated memory per operation differs (only if both runs used {@code -prof gc}).
 * </ul>
 */
public final class CompareResults {

  /** Differences of medians smaller than this, in percent, are considered noise. */
  static final double THRESHOLD_PERCENT = 2.0;

  /** Differences of allocation smaller than this, in bytes per operation, are ignored. */
  static final double ALLOC_THRESHOLD_BYTES = 1.0;

  private static final String ALLOC_METRIC = "gc.alloc.rate.norm";

  /** The results of one benchmark with one combination of parameters. */
  record Result(String key, double[] forks, Double allocPerOp) {
    double median()   { return CompareResults.median(forks); }
    double min()      { return Arrays.stream(forks).min().orElse(Double.NaN); }
    double max()      { return Arrays.stream(forks).max().orElse(Double.NaN); }
  }

  private CompareResults() {}

  public static void main(String... args) throws IOException {
    Locale.setDefault(Locale.US);
    if (args.length != 2) {
      System.err.println("Usage: CompareResults <baseline.json> <candidate.json>");
      System.exit(2);
    }
    final Map<String, Result> base = load(Path.of(args[0]));
    final Map<String, Result> cand = load(Path.of(args[1]));
    System.out.printf("Baseline:  %s%nCandidate: %s%n", args[0], args[1]);
    System.out.printf("Compared by medians over forks; threshold %.1f%%%n%n", THRESHOLD_PERCENT);
    compare(base, cand);
  }

  private static void compare(Map<String, Result> base, Map<String, Result> cand) {
    final int keyWidth = base.keySet().stream().filter(cand::containsKey).mapToInt(String::length).max().orElse(10);
    final String header = String.format("%-" + keyWidth + "s %10s %10s %8s   %-21s %-21s %s",
        "Benchmark", "Baseline", "Candidate", "Diff", "Baseline forks", "Candidate forks", "");
    System.out.println(header);
    System.out.println("-".repeat(header.length() + 6));

    int slower = 0, faster = 0, unclear = 0, allocChanged = 0, same = 0;
    final List<String> toRecheck = new ArrayList<>();
    for (final Result b : base.values()) {
      final Result c = cand.get(b.key());
      if (c == null) continue;
      final double diff = (c.median() - b.median()) / b.median() * 100;
      String mark = "";
      if (Math.abs(diff) > THRESHOLD_PERCENT) {
        if (c.min() > b.max())        { mark = "SLOWER"; slower++; }
        else if (c.max() < b.min())   { mark = "faster"; faster++; }
        else                          { mark = "?";      unclear++; toRecheck.add(b.key()); }
      } else same++;
      if (b.allocPerOp() != null && c.allocPerOp() != null
          && Math.abs(c.allocPerOp() - b.allocPerOp()) > ALLOC_THRESHOLD_BYTES) {
        mark += String.format(" ALLOC %.0f -> %.0f B/op", b.allocPerOp(), c.allocPerOp());
        allocChanged++;
      }
      System.out.printf("%-" + keyWidth + "s %10s %10s %+7.1f%%   %-21s %-21s %s%n",
          b.key(), fmt(b.median()), fmt(c.median()), diff, range(b), range(c), mark);
    }

    System.out.printf("%nUnchanged: %d, faster: %d, SLOWER: %d, unclear (?): %d%s%n",
        same, faster, slower, unclear, allocChanged > 0 ? ", allocation changed: " + allocChanged : "");
    if (!toRecheck.isEmpty()) {
      System.out.println("\nRecheck with more forks (e.g. -f 10) on both versions:");
      toRecheck.forEach(k -> System.out.println("  " + k));
    }
    reportMissing("Only in baseline:", base, cand);
    reportMissing("Only in candidate:", cand, base);
  }

  private static void reportMissing(String title, Map<String, Result> from, Map<String, Result> other) {
    final List<String> missing = from.keySet().stream().filter(k -> !other.containsKey(k)).toList();
    if (!missing.isEmpty()) {
      System.out.println("\n" + title);
      missing.forEach(k -> System.out.println("  " + k));
    }
  }

  /** Reads a JMH JSON result file; the keys are like {@code QuadArithmeticBench.add_instance [dataSet=NORMAL]}. */
  static Map<String, Result> load(Path file) throws IOException {
    final Map<String, Result> results = new LinkedHashMap<>();
    try (Reader reader = Files.newBufferedReader(file)) {
      for (final JsonElement element : JsonParser.parseReader(reader).getAsJsonArray()) {
        final Result r = parseResult(element.getAsJsonObject());
        results.put(r.key(), r);
      }
    }
    return results;
  }

  private static Result parseResult(JsonObject json) {
    final String fullName = json.get("benchmark").getAsString();
    // Drop the package: keep the name from the first class name on (e.g. LargeArrayBench.Size4M.add_instance)
    final String[] parts = fullName.split("\\.");
    int first = 0;
    while (first < parts.length - 2 && !Character.isUpperCase(parts[first].charAt(0))) first++;
    String key = String.join(".", Arrays.copyOfRange(parts, first, parts.length));
    if (json.has("params")) {
      key += json.getAsJsonObject("params").entrySet().stream()
          .map(e -> e.getKey() + "=" + e.getValue().getAsString())
          .collect(Collectors.joining(", ", " [", "]"));
    }
    final JsonObject primary = json.getAsJsonObject("primaryMetric");
    final JsonArray rawData = primary.getAsJsonArray("rawData");   // one array of iteration scores per fork
    final double[] forks = new double[rawData.size()];
    for (int i = 0; i < forks.length; i++) {
      final JsonArray iterations = rawData.get(i).getAsJsonArray();
      double sum = 0;
      for (final JsonElement it : iterations) sum += it.getAsDouble();
      forks[i] = sum / iterations.size();
    }
    Double alloc = null;
    final JsonObject secondary = json.getAsJsonObject("secondaryMetrics");
    if (secondary != null && secondary.has(ALLOC_METRIC))
      alloc = secondary.getAsJsonObject(ALLOC_METRIC).get("score").getAsDouble();
    return new Result(key, forks, alloc);
  }

  static double median(double[] values) {
    final double[] sorted = values.clone();
    Arrays.sort(sorted);
    final int n = sorted.length;
    return n % 2 == 1 ? sorted[n / 2] : (sorted[n / 2 - 1] + sorted[n / 2]) / 2;
  }

  /** 3 significant digits at least: 1.23, 12.3, 123, 1234 */
  private static String fmt(double v) {
    return v < 10 ? String.format("%.2f", v) : v < 100 ? String.format("%.1f", v) : String.format("%.0f", v);
  }

  private static String range(Result r) {
    return fmt(r.min()) + " .. " + fmt(r.max()) + " (" + r.forks().length + ")";
  }

}

package com.mvohm.quadruple.quadruple_benchmark;

import java.io.BufferedReader;
import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.io.PrintWriter;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.time.ZonedDateTime;
import java.time.format.DateTimeFormatter;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.DoubleSummaryStatistics;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Properties;
import java.util.Set;
import java.util.concurrent.TimeUnit;
import java.util.function.Consumer;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import com.google.gson.GsonBuilder;
import com.google.gson.JsonArray;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;

/**
 * Runs the benchmarks and saves everything about the run into {@code results/<YYYY_MM_DD>/}:
 * <ul>
 * <li>{@code <version>_<label>_<HHMM>.log} -- the description of the machine, then the console output of JMH,
 *     in which the repeated description of the environment ({@code # JMH version}, {@code # VM options}, ...)
 *     is only kept where it changes;
 * <li>{@code <version>_<label>_<HHMM>.json} -- the results of JMH;
 * <li>the tables made from them by {@link ResultTables}.
 * </ul>
 * {@code <version>} is the version of Quadruple under test; {@code <label>} is {@code full} for a run of all the
 * benchmarks, or made of the benchmark names given (e.g. {@code LargeArrayBench}).
 *
 * <p>Usage: {@code java -cp target/benchmarks-<version>.jar com.mvohm.quadruple.quadruple_benchmark.RunBenchmarks
 * [JMH options and benchmark names]} (or {@code ./run.sh}, or as a Java application from the IDE).
 * The arguments are passed to JMH as they are, e.g. {@code LargeArrayBench -e Size16M -prof gc}.
 * JMH runs in a separate process with the same JVM and class path.
 * The directory for the results can be changed with {@code -Dresults.dir=<dir>}.
 *
 * <p><b>Cooling.</b> On a machine whose CPU slows down when hot (see {@link Cooling}), each benchmark with each
 * combination of its parameters runs in a JMH process of its own, after the CPU has cooled down. The frequency and
 * the temperature of the CPU are read by this process (not by the JVM of the benchmark, see {@link SensorReadings})
 * at the end of each measurement iteration, and added to the results as the secondary metrics {@code cpu.freq} and
 * {@code cpu.temp}. If the frequency of the CPU dropped during some fork, the benchmark is run again
 * after cooling down further (at most 3 attempts), and the attempt whose slowest fork ran at the highest
 * frequency goes into the results. The waits and the retries are reported on the console and in the log.
 * {@code -Dcooling=off} runs all the benchmarks in one JMH process, without cooling.
 * The JMH options for listing ({@code -l}, {@code -lp}, {@code -h}, ...) just run JMH, without saving anything.
 */
public final class RunBenchmarks {

  /** The lines of the JMH header of each benchmark that describe the environment; kept only when they change. */
  private static final Set<String> ENVIRONMENT_KEYS = Set.of("JMH version", "VM version", "VM invoker", "VM options",
      "Blackhole mode", "Warmup", "Measurement", "Timeout", "Threads", "Benchmark mode");

  /** JMH options without a value; all the others take one. */
  private static final Set<String> OPTIONS_WITHOUT_VALUE = Set.of("-h", "-l", "-lp", "-lrf", "-lprof");

  /** JMH options that only list something. */
  private static final Set<String> LISTING_OPTIONS = OPTIONS_WITHOUT_VALUE;

  /** Separates the description of the machine from the JMH output in the log (read by {@link ResultTables}). */
  static final String ENV_SEPARATOR = "=".repeat(100);

  private static final int MAX_ATTEMPTS = 3;

  /** The log, while it is open. */
  private static PrintWriter log;
  /** For {@link #isRepeatedHeader}. */
  private static final Map<String, String> lastHeader = new HashMap<>();
  /**
   * The paragraphs JMH prints at the end of each run ("REMEMBER: The numbers below are just data...",
   * "NOTE: Current JVM experimentally supports Compiler Blackholes..."), by their beginnings; each is logged once.
   */
  private static final List<String> REMINDERS = List.of("REMEMBER:", "NOTE:");
  private static final Set<String> remindersLogged = new HashSet<>();
  private static boolean skippingReminder;
  /** The JMH process running now, to stop it if this one is stopped. */
  private static volatile Process jmh;
  /** The directory for the results of the single JMH runs, to delete it if this process is stopped. */
  private static volatile Path tmpDir;

  private RunBenchmarks() {}

  public static void main(String... args) throws IOException, InterruptedException {
    Locale.setDefault(Locale.ROOT);
    if (Arrays.stream(args).anyMatch(LISTING_OPTIONS::contains))
      System.exit(new ProcessBuilder(jmhCommand(List.of(args))).inheritIO().start().waitFor());
    Runtime.getRuntime().addShutdownHook(new Thread(() -> {
      final Process p = jmh;
      if (p != null) p.destroy();
      final Path tmp = tmpDir;
      if (tmp != null) deleteDirectory(tmp);
    }));

    final ZonedDateTime start = ZonedDateTime.now().truncatedTo(ChronoUnit.SECONDS);
    final String version = quadrupleVersion();
    final Path dir = Path.of(System.getProperty("results.dir", "results"),
                             start.format(DateTimeFormatter.ofPattern("yyyy_MM_dd")));
    Files.createDirectories(dir);
    final String name = version + "_" + label(args) + "_" + start.format(DateTimeFormatter.ofPattern("HHmm"));
    final Path logFile = dir.resolve(name + ".log"), json = dir.resolve(name + ".json");
    if (Files.exists(logFile) || Files.exists(json)) {
      System.err.println("Results of a run with the same name already exist: " + dir.resolve(name) + ".*");
      System.exit(1);
    }

    final Cooling cooling = Cooling.create(RunBenchmarks::say);   // To the console; to the log once it is open
    final List<String> env = environment(version, start, args, cooling);

    final int exitCode;
    try (PrintWriter out = new PrintWriter(Files.newBufferedWriter(logFile), true)) {
      env.forEach(out::println);
      out.println(ENV_SEPARATOR);
      env.forEach(System.out::println);
      System.out.println(ENV_SEPARATOR);
      System.out.println("Log: " + logFile);
      System.out.println();
      log = out;

      if (cooling == null) {
        final List<String> jmhArgs = new ArrayList<>(List.of(args));
        jmhArgs.addAll(List.of("-rf", "json", "-rff", json.toString()));
        exitCode = runJmh(jmhArgs);
      } else {
        exitCode = runWithCooling(args, json, cooling);
      }
      final Duration duration = Duration.between(start, ZonedDateTime.now());
      say(String.format("%nFinished: %s, duration %s, exit code %d",
          ZonedDateTime.now().truncatedTo(ChronoUnit.SECONDS).toOffsetDateTime(), hms(duration), exitCode));
      log = null;
    }

    if (Files.exists(json)) {
      System.out.println();
      ResultTables.process(json);
    }
    System.exit(exitCode);
  }

  /** Prints the line to the console and to the log. */
  private static void say(String line) {
    System.out.println(line);
    if (log != null) log.println(line);
  }

  private static String hms(Duration d) {
    return String.format("%d:%02d:%02d", d.toHours(), d.toMinutesPart(), d.toSecondsPart());
  }

  /** The command running JMH with the given arguments, with the same JVM and class path. */
  private static List<String> jmhCommand(List<String> jmhArgs) {
    final List<String> command = new ArrayList<>(List.of(
        Path.of(System.getProperty("java.home"), "bin", "java").toString(),
        "-cp", System.getProperty("java.class.path"), "org.openjdk.jmh.Main"));
    command.addAll(jmhArgs);
    return command;
  }

  /** Runs JMH, copying its output to the console and to the log. Returns its exit code. */
  private static int runJmh(List<String> jmhArgs) throws IOException, InterruptedException {
    return runJmh(jmhArgs, line -> {});
  }

  /**
   * Runs JMH, copying its output to the console and to the log; each line of the output first goes to
   * {@code listener}. Returns the exit code of JMH.
   */
  private static int runJmh(List<String> jmhArgs, Consumer<String> listener) throws IOException, InterruptedException {
    final Process process = new ProcessBuilder(jmhCommand(jmhArgs)).redirectErrorStream(true).start();
    jmh = process;
    try (BufferedReader reader = new BufferedReader(
              new InputStreamReader(process.getInputStream(), StandardCharsets.UTF_8))) {
      String line;
      while ((line = reader.readLine()) != null) {
        listener.accept(line);
        System.out.println(line);
        if (!isRepeatedHeader(line) && !isRepeatedReminder(line)) log.println(line);
      }
    }
    final int exitCode = process.waitFor();
    jmh = null;
    return exitCode;
  }

  /** Whether the line is a line of the JMH header describing the environment, the same as for the previous benchmark. */
  private static boolean isRepeatedHeader(String line) {
    if (!line.startsWith("# ")) return false;
    final int colon = line.indexOf(':');
    if (colon < 0) return false;
    final String key = line.substring(2, colon);
    if (!ENVIRONMENT_KEYS.contains(key)) return false;
    return line.equals(lastHeader.put(key, line));
  }

  /** Whether the line belongs to a repetition of a reminder printed by JMH at the end of each run. */
  private static boolean isRepeatedReminder(String line) {
    for (final String reminder : REMINDERS)
      if (line.startsWith(reminder)) skippingReminder = !remindersLogged.add(reminder);
    if (!skippingReminder) return false;
    if (line.isBlank()) skippingReminder = false;
    return true;
  }

  // ---- Running with cooling -----------------------------------------------------------------------------------

  /** A benchmark with the values of its parameters. */
  private record Combination(String benchmark, Map<String, String> params) {
    @Override
    public String toString() {
      final String shortName = benchmark.replaceFirst("^([a-z_0-9]+\\.)+", "");   // Without the package
      return params.isEmpty() ? shortName : shortName + " " + params;
    }
  }

  /** The arguments of the run, split up. */
  private record Arguments(List<String> selection, List<String> options, Map<String, List<String>> params) {}

  /**
   * Runs each benchmark with each combination of its parameters in a JMH process of its own, cooling the CPU
   * down before it and retrying it if the CPU slowed down. Writes the chosen results into {@code json}.
   */
  private static int runWithCooling(String[] args, Path json, Cooling cooling)
      throws IOException, InterruptedException {
    final Arguments arguments = splitArguments(args);
    final List<Combination> combinations = combinations(arguments);
    if (combinations.isEmpty()) {
      say("No benchmarks match " + String.join(" ", arguments.selection()));
      return 1;
    }
    final List<String> options = new ArrayList<>(arguments.options());

    final Path tmp = Files.createTempDirectory("jmh-cooling");
    tmpDir = tmp;
    final JsonArray results = new JsonArray();
    final List<String> retried = new ArrayList<>(), failed = new ArrayList<>();
    int coolingLevel = 0;
    try {
      for (int i = 0; i < combinations.size(); i++) {
        final Combination combination = combinations.get(i);
        say(String.format("%n>>> [%d/%d] %s", i + 1, combinations.size(), combination));
        cooling.coolDown(coolingLevel, coolingLevel == 0 ? "before the benchmark" : "after 3 attempts");
        coolingLevel = 0;

        final List<JsonObject> attempts = new ArrayList<>();
        final List<double[]> frequencies = new ArrayList<>();
        double best = Double.NaN;
        for (int attempt = 1; attempt <= MAX_ATTEMPTS; attempt++) {
          if (attempt > 1) cooling.coolDown(attempt - 1, "before attempt " + attempt + " of " + MAX_ATTEMPTS);
          final Path file = tmp.resolve(i + "_" + attempt + ".json");
          final List<String> jmhArgs = new ArrayList<>(options);
          jmhArgs.add("^" + combination.benchmark().replace(".", "\\.") + "$");
          combination.params().forEach((k, v) -> jmhArgs.addAll(List.of("-p", k + "=" + v)));
          jmhArgs.addAll(List.of("-rf", "json", "-rff", file.toString()));
          final SensorReadings sensors = new SensorReadings();
          final int exitCode = runJmh(jmhArgs, sensors::onLine);
          final JsonObject result = readResult(file);
          if (result == null) {
            say(String.format("*** %s failed (JMH exit code %d)", combination, exitCode));
            failed.add(combination.toString());
            break;
          }
          sensors.addTo(result);
          attempts.add(result);
          final double[] forks = forkFrequencies(result);
          frequencies.add(forks);
          final String cpu = cpuSummary(forks, result);
          if (!cpu.isEmpty()) say(cpu);
          if (forks.length == 0) break;   // No frequency: cannot tell
          best = Double.isNaN(best) ? Arrays.stream(forks).max().getAsDouble()
                                    : Math.max(best, Arrays.stream(forks).max().getAsDouble());
          final List<Integer> slow = cooling.slowForks(forks, best);
          if (slow.isEmpty()) break;
          say(slowdownMessage(forks, slow, best)
              + (attempt < MAX_ATTEMPTS ? "; running it again"
                                        : "; taking the attempt whose slowest fork was the fastest"));
          if (attempt == MAX_ATTEMPTS) coolingLevel = 2;
        }
        if (attempts.isEmpty()) continue;
        int chosen = 0;
        for (int a = 1; a < attempts.size(); a++)
          if (min(frequencies.get(a)) > min(frequencies.get(chosen))) chosen = a;
        results.add(attempts.get(chosen));
        if (attempts.size() > 1) {
          final String note = String.format("%s: %d attempts, taken attempt %d", combination, attempts.size(), chosen + 1);
          retried.add(note);
          say(">>> " + note);
        }
      }
    } finally {
      deleteDirectory(tmp);
      tmpDir = null;
    }

    if (!results.isEmpty())
      Files.writeString(json, new GsonBuilder().setPrettyPrinting().disableHtmlEscaping().create().toJson(results));
    say(String.format("%nWaited for the CPU to cool down: %s in all", hms(Duration.ofSeconds(
        Math.round(cooling.totalWaitSeconds())))));
    say(retried.isEmpty() ? "No retries" : "Retried (the CPU slowed down):");
    retried.forEach(r -> say("  " + r));
    if (!failed.isEmpty()) {
      say("Failed:");
      failed.forEach(f -> say("  " + f));
    }
    return failed.isEmpty() ? 0 : 1;
  }

  /** Deletes the directory with the files in it (no subdirectories); ignores errors. */
  private static void deleteDirectory(Path dir) {
    try (var files = Files.list(dir)) {
      for (final Path f : files.toList()) Files.deleteIfExists(f);
      Files.deleteIfExists(dir);
    } catch (final IOException | RuntimeException e) {
      // Nothing to do
    }
  }

  /**
   * E.g. ">>> CPU: 4560 / 4550 / 4540 MHz by fork, 79-88 °C": the frequency of each fork (the median over its
   * iterations) and the range of the temperature at the ends of the iterations; empty if not measured.
   */
  private static String cpuSummary(double[] forks, JsonObject result) {
    if (forks.length == 0) return "";
    final StringBuilder sb = new StringBuilder(">>> CPU: ");
    for (int i = 0; i < forks.length; i++) sb.append(i == 0 ? "" : " / ").append(Math.round(forks[i]));
    sb.append(" MHz by fork");
    final JsonObject secondary = result.getAsJsonObject("secondaryMetrics");
    if (secondary != null && secondary.has(ThermalProfiler.TEMPERATURE)) {
      final DoubleSummaryStatistics temps = new DoubleSummaryStatistics();
      for (final var fork : secondary.getAsJsonObject(ThermalProfiler.TEMPERATURE).getAsJsonArray("rawData"))
        for (final var v : fork.getAsJsonArray()) temps.accept(v.getAsDouble());
      if (temps.getCount() > 0) sb.append(String.format(", %.0f-%.0f °C", temps.getMin(), temps.getMax()));
    }
    return sb.toString();
  }

  /** E.g. "CPU slowdown: fork 2 at 4363 MHz, 3.4 % below the fastest fork (4520 MHz)" */
  private static String slowdownMessage(double[] forks, List<Integer> slow, double best) {
    final StringBuilder sb = new StringBuilder("CPU slowdown: ");
    for (int k = 0; k < slow.size(); k++) {
      final double f = forks[slow.get(k)];
      sb.append(k == 0 ? "fork " : ", fork ").append(slow.get(k) + 1)
        .append(String.format(" at %.0f MHz, %.1f %% below", f, (1 - f / best) * 100));
    }
    return sb.append(String.format(" the fastest fork (%.0f MHz)", best)).toString();
  }

  private static double min(double[] values) {
    return values.length == 0 ? Double.NaN : Arrays.stream(values).min().getAsDouble();
  }

  /** The only result in the JMH JSON file, or null if there is none (the benchmark failed). */
  private static JsonObject readResult(Path file) {
    try {
      final JsonArray array = JsonParser.parseString(Files.readString(file)).getAsJsonArray();
      return array.isEmpty() ? null : array.get(0).getAsJsonObject();
    } catch (final IOException | RuntimeException e) {
      return null;
    }
  }

  /**
   * The CPU frequency and temperature, read by this process at the end of each measurement iteration of a JMH run
   * (when JMH prints {@code Iteration n: ...}), per fork.
   *
   * <p>They are read here rather than by a profiler in the JVM of the benchmark ({@link ThermalProfiler}), because
   * that one affects the results: with it, {@code multiply} on subnormal numbers ran ~19 % slower (probably a different
   * JIT compilation: its thread runs JDK code shared with the benchmark). Reading the sensors from another process
   * does not interrupt the CPU core of the benchmark (checked by the count of IPIs in {@code /proc/interrupts}).
   * The frequency read is the one of the fastest core over the last few milliseconds, i.e. at the end of the iteration.
   */
  static final class SensorReadings {
    private final List<List<Double>> frequencies = new ArrayList<>(), temperatures = new ArrayList<>();

    void onLine(String line) {
      if (line.startsWith("# Fork:")) {
        frequencies.add(new ArrayList<>());
        temperatures.add(new ArrayList<>());
      } else if (line.startsWith("Iteration ") && !frequencies.isEmpty()) {   // A measurement iteration has ended
        final double freq = ThermalProfiler.maxFrequencyMHz(), temp = ThermalProfiler.temperature();
        if (!Double.isNaN(freq)) frequencies.get(frequencies.size() - 1).add(freq);
        if (!Double.isNaN(temp)) temperatures.get(temperatures.size() - 1).add(temp);
      }
    }

    /** Adds the readings to the JMH result as secondary metrics, unless it already has them (from ThermalProfiler). */
    void addTo(JsonObject result) {
      JsonObject secondary = result.getAsJsonObject("secondaryMetrics");
      if (secondary == null) {
        secondary = new JsonObject();
        result.add("secondaryMetrics", secondary);
      }
      if (!secondary.has(ThermalProfiler.FREQUENCY)) addMetric(secondary, ThermalProfiler.FREQUENCY, "MHz", frequencies, false);
      if (!secondary.has(ThermalProfiler.TEMPERATURE)) addMetric(secondary, ThermalProfiler.TEMPERATURE, "°C", temperatures, true);
    }

    /** A metric in the format of JMH: the score (the mean, or the maximum) and the raw data per fork. */
    private static void addMetric(JsonObject secondary, String name, String unit, List<List<Double>> forks,
                                  boolean max) {
      if (forks.isEmpty() || forks.stream().anyMatch(List::isEmpty)) return;
      final JsonArray rawData = new JsonArray();
      final DoubleSummaryStatistics all = new DoubleSummaryStatistics();
      for (final List<Double> fork : forks) {
        final JsonArray iterations = new JsonArray();
        fork.forEach(v -> {
          iterations.add(v);
          all.accept(v);
        });
        rawData.add(iterations);
      }
      final JsonObject metric = new JsonObject();
      metric.addProperty("score", max ? all.getMax() : all.getAverage());
      metric.addProperty("scoreError", "NaN");
      metric.addProperty("scoreUnit", unit);
      metric.add("rawData", rawData);
      secondary.add(name, metric);
    }
  }

  /**
   * The CPU frequency of each fork, from {@link SensorReadings} (or {@link ThermalProfiler}); empty if none.
   * The median over the iterations: a single reading is sometimes several % off (3.9 GHz amid 4.55 GHz),
   * which would shift the mean of 5 readings by ~3 % and cause a needless retry.
   */
  private static double[] forkFrequencies(JsonObject result) {
    final JsonObject secondary = result.getAsJsonObject("secondaryMetrics");
    if (secondary == null || !secondary.has(ThermalProfiler.FREQUENCY)) return new double[0];
    final JsonArray forks = secondary.getAsJsonObject(ThermalProfiler.FREQUENCY).getAsJsonArray("rawData");
    final double[] medians = new double[forks.size()];
    for (int i = 0; i < medians.length; i++) {
      final double[] values = new double[forks.get(i).getAsJsonArray().size()];
      for (int k = 0; k < values.length; k++) values[k] = forks.get(i).getAsJsonArray().get(k).getAsDouble();
      Arrays.sort(values);
      final int n = values.length;
      medians[i] = n == 0 ? Double.NaN : n % 2 == 1 ? values[n / 2] : (values[n / 2 - 1] + values[n / 2]) / 2;
    }
    return medians;
  }

  /**
   * Splits the arguments into the selection of benchmarks (names and {@code -e}), the values of the parameters
   * ({@code -p}) and the other options. The JMH options for the result file are dropped.
   */
  private static Arguments splitArguments(String[] args) {
    final List<String> selection = new ArrayList<>(), options = new ArrayList<>();
    final Map<String, List<String>> params = new LinkedHashMap<>();
    for (int i = 0; i < args.length; i++) {
      final String arg = args[i];
      if (!arg.startsWith("-")) {
        selection.add(arg);
        continue;
      }
      final int eq = arg.indexOf('=');
      final String option = eq > 0 ? arg.substring(0, eq) : arg;
      final boolean separateValue = eq < 0 && !OPTIONS_WITHOUT_VALUE.contains(arg) && i + 1 < args.length;
      final String value = eq > 0 ? arg.substring(eq + 1) : separateValue ? args[++i] : null;
      switch (option) {
        case "-e" -> selection.addAll(List.of("-e", value));
        case "-p" -> {
          final int e = value.indexOf('=');
          params.put(value.substring(0, e), List.of(value.substring(e + 1).split(",")));
        }
        case "-rf", "-rff" -> {}
        default -> {
          options.add(arg);
          if (separateValue) options.add(value);
        }
      }
    }
    return new Arguments(selection, options, params);
  }

  /**
   * The selected benchmarks with all the combinations of their parameters (the values given with {@code -p},
   * or else all the values declared), as listed by {@code jmh -lp}.
   */
  private static List<Combination> combinations(Arguments arguments) throws IOException, InterruptedException {
    final List<String> listArgs = new ArrayList<>(arguments.selection());
    listArgs.add("-lp");
    final Process process = new ProcessBuilder(jmhCommand(listArgs)).redirectErrorStream(true).start();
    final List<String> lines;
    try (BufferedReader reader = new BufferedReader(
              new InputStreamReader(process.getInputStream(), StandardCharsets.UTF_8))) {
      lines = reader.lines().toList();
    }
    if (process.waitFor() != 0) throw new IOException("Cannot list the benchmarks:\n" + String.join("\n", lines));

    final Pattern paramLine = Pattern.compile("\\s+param \"(\\w+)\" = \\{(.*)}");
    final List<Combination> combinations = new ArrayList<>();
    String benchmark = null;
    Map<String, List<String>> params = new LinkedHashMap<>();
    for (final String line : lines.subList(1, lines.size())) {   // The first line is "Benchmarks:"
      final Matcher m = paramLine.matcher(line);
      if (m.matches()) {
        final String param = m.group(1);
        params.put(param, arguments.params().getOrDefault(param, List.of(m.group(2).split(",\\s*"))));
      } else if (!line.isBlank()) {
        if (benchmark != null) addCombinations(combinations, benchmark, params);
        benchmark = line.trim();
        params = new LinkedHashMap<>();
      }
    }
    if (benchmark != null) addCombinations(combinations, benchmark, params);
    return combinations;
  }

  /** Adds the combinations of the values of the parameters (the first parameter changing the slowest). */
  private static void addCombinations(List<Combination> combinations, String benchmark,
                                      Map<String, List<String>> params) {
    List<Map<String, String>> partial = List.of(Map.of());
    for (final var param : params.entrySet()) {
      final List<Map<String, String>> next = new ArrayList<>();
      for (final Map<String, String> p : partial)
        for (final String value : param.getValue()) {
          final Map<String, String> extended = new LinkedHashMap<>(p);
          extended.put(param.getKey(), value);
          next.add(extended);
        }
      partial = next;
    }
    for (final Map<String, String> p : partial) combinations.add(new Combination(benchmark, p));
  }

  /** "full" if no benchmarks are named, otherwise the names (the arguments that are not options or their values). */
  static String label(String... args) {
    final List<String> names = new ArrayList<>();
    for (int i = 0; i < args.length; i++) {
      if (args[i].startsWith("-")) {
        if (!OPTIONS_WITHOUT_VALUE.contains(args[i]) && !args[i].contains("=")) i++;   // Skip the value
      } else {
        names.add(args[i]);
      }
    }
    if (names.isEmpty()) return "full";
    String label = String.join("+", names).replaceAll("[^A-Za-z0-9+]+", "_").replaceAll("^_|_$", "");
    if (label.length() > 60) label = label.substring(0, 60);
    return label.isEmpty() ? "custom" : label;
  }

  /** The version of Quadruple on the class path, from the Maven properties in its jar (or its Eclipse project). */
  static String quadrupleVersion() {
    try (InputStream in = RunBenchmarks.class.getResourceAsStream(
             "/META-INF/maven/com.mvohm.quadruple/Quadruple/pom.properties")) {
      if (in != null) {
        final Properties p = new Properties();
        p.load(in);
        return p.getProperty("version", "unknown");
      }
    } catch (final IOException e) {
      // Fall through
    }
    return "unknown";
  }

  // ---- The description of the environment ---------------------------------------------------------------------

  private static List<String> environment(String version, ZonedDateTime start, String[] args, Cooling cooling) {
    final List<String> env = new ArrayList<>();
    env.add("Quadruple version: " + version);
    env.add("Date: " + start.toOffsetDateTime());
    final List<String> commit = run("git", "rev-parse", "--short", "HEAD");
    if (!commit.isEmpty())
      env.add("Benchmarks commit: " + commit.get(0)
          + (run("git", "status", "--porcelain", "--untracked-files=no").isEmpty() ? "" : " + uncommitted changes"));
    env.add("Run: " + (args.length == 0 ? "all benchmarks" : String.join(" ", args)));
    env.add("Cooling: " + (cooling == null ? "off (all the benchmarks in one JMH process)" : cooling.description()));
    env.add("");

    final List<String> lscpu = run("lscpu");
    for (final String line : lscpu)
      if (line.startsWith("Model name:")) env.add("CPU: " + line.substring(line.indexOf(':') + 1).trim());
    for (final String key : List.of("CPU(s):", "Thread(s) per core:", "Core(s) per socket:", "Socket(s):",
                                    "CPU max MHz:", "L1d cache:", "L2 cache:", "L3 cache:"))
      lscpu.stream().filter(l -> l.startsWith(key)).findFirst().ifPresent(env::add);
    if (lscpu.isEmpty())
      env.add("CPU: " + System.getProperty("os.arch") + ", " + Runtime.getRuntime().availableProcessors() + " threads");
    env.add("");

    final String freq = cpuFrequencySettings();
    if (!freq.isEmpty()) env.add("CPU freq: " + freq);
    final String memory = readFirst("/proc/meminfo", "MemTotal:");
    if (!memory.isEmpty())
      env.add(String.format("Memory: %.1f GiB",
          Long.parseLong(memory.replaceAll("\\D+", "")) / 1024.0 / 1024.0));
    final String os = readFirst("/etc/os-release", "PRETTY_NAME=");
    env.add("OS: " + (os.isEmpty() ? System.getProperty("os.name") : os.substring(os.indexOf('=') + 1).replace("\"", ""))
        + ", kernel " + System.getProperty("os.version"));
    env.add("");

    final List<String> javaVersion = run(Path.of(System.getProperty("java.home"), "bin", "java").toString(), "-version");
    env.addAll(javaVersion.isEmpty()
        ? List.of("Java: " + System.getProperty("java.vm.vendor") + " " + System.getProperty("java.runtime.version"))
        : javaVersion);
    return env;
  }

  /** E.g. driver amd-pstate-epp, governor powersave, EPP balance_performance, power profile "balanced", on AC power */
  private static String cpuFrequencySettings() {
    final List<String> parts = new ArrayList<>();
    final String cpufreq = "/sys/devices/system/cpu/cpu0/cpufreq/";
    addIfPresent(parts, "driver ", readFirst(cpufreq + "scaling_driver", ""));
    addIfPresent(parts, "governor ", readFirst(cpufreq + "scaling_governor", ""));
    addIfPresent(parts, "EPP ", readFirst(cpufreq + "energy_performance_preference", ""));
    final List<String> profile = run("powerprofilesctl", "get");
    if (!profile.isEmpty()) parts.add("power profile \"" + profile.get(0).trim() + "\"");
    try (var supplies = Files.list(Path.of("/sys/class/power_supply"))) {
      for (final Path supply : supplies.toList())
        if (readFirst(supply.resolve("type").toString(), "").equals("Mains"))
          parts.add(readFirst(supply.resolve("online").toString(), "").equals("1") ? "on AC power" : "on battery");
    } catch (final IOException | RuntimeException e) {
      // No information on power supply
    }
    return String.join(", ", parts);
  }

  private static void addIfPresent(List<String> parts, String prefix, String value) {
    if (!value.isEmpty()) parts.add(prefix + value);
  }

  /** The first line of the file starting with the given prefix, trimmed; an empty string if none or no file. */
  private static String readFirst(String file, String prefix) {
    try {
      return Files.readAllLines(Path.of(file)).stream().filter(l -> l.startsWith(prefix)).findFirst()
          .map(String::trim).orElse("");
    } catch (final IOException | RuntimeException e) {
      return "";
    }
  }

  /** The output of the command (stdout and stderr), or an empty list if it fails. */
  private static List<String> run(String... command) {
    try {
      final Process process = new ProcessBuilder(command).redirectErrorStream(true).start();
      final List<String> lines;
      try (BufferedReader reader = new BufferedReader(new InputStreamReader(process.getInputStream()))) {
        lines = reader.lines().toList();
      }
      if (!process.waitFor(10, TimeUnit.SECONDS) || process.exitValue() != 0) return List.of();
      return lines;
    } catch (final IOException e) {
      return List.of();
    } catch (final InterruptedException e) {
      Thread.currentThread().interrupt();
      return List.of();
    }
  }

}

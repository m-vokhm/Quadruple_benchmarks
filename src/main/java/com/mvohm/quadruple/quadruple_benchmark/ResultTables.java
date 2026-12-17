package com.mvohm.quadruple.quadruple_benchmark;

import java.io.IOException;
import java.io.Reader;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.stream.Collectors;

import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;

/**
 * Makes human-readable tables from a JMH result file ({@code -rf json}).
 *
 * <p>Usage: {@code java -cp target/benchmarks-<version>.jar com.mvohm.quadruple.quadruple_benchmark.ResultTables
 * <result.json>...}
 *
 * <p>For {@code <name>.json}, writes next to it:
 * <ul>
 * <li>{@code <name>.summary.md}, {@code <name>.summary.tsv} -- compact tables with the most important figures:
 *     Quadruple versus BigDecimal, the {@code NORMAL} data set only;
 * <li>{@code <name>.details.md}, {@code <name>.details.tsv} -- all the data: every iteration of every fork.
 * </ul>
 * The {@code .md} files are Markdown tables for reading, the {@code .tsv} files contain the same tables with
 * tab-separated columns (each number in a separate column) to be pasted into a spreadsheet.
 * The description of the machine from {@code <name>.env.txt} or from the beginning of {@code <name>.log}
 * (see {@link RunBenchmarks}) is included into the headers.
 *
 * <p>The value of a benchmark is the <b>median over forks</b> of the mean times of the forks;
 * {@code ±} is the half-range {@code (max - min) / 2} of the fork means. A fork whose mean differs from the median
 * by more than {@value #OUTLIER_PERCENT}% is an outlier: it is excluded from the {@code ±}, the value is marked
 * with {@code *} and the fork is listed in a note below the table.
 */
public final class ResultTables {

  /** A fork whose mean differs from the median of the forks by more than this, in percent, is an outlier. */
  static final double OUTLIER_PERCENT = 5.0;

  private static final String CPU = "cpu.time.norm", CORES = "cpu.cores", PAUSE = "gc.pause.norm",
                              ALLOC = "gc.alloc.rate.norm", FREQ = "cpu.freq", TEMP = "cpu.temp";

  private ResultTables() {}

  public static void main(String... args) throws IOException {
    Locale.setDefault(Locale.ROOT);
    if (args.length == 0) {
      System.err.println("Usage: ResultTables <result.json>...");
      System.exit(2);
    }
    for (final String arg : args)
      process(Path.of(arg));
  }

  /** Writes the tables for the given JMH result file; returns the paths of the written files. */
  public static List<Path> process(Path jsonFile) throws IOException {
    final String name = jsonFile.getFileName().toString().replaceFirst("\\.json$", "");
    final Path dir = jsonFile.toAbsolutePath().getParent();
    final List<String> env = environment(dir, name);
    final Runs runs = Runs.load(jsonFile);

    final List<Path> written = new ArrayList<>();
    final Doc summary = new Builder(runs, name, env).summary();
    final Doc details = new Builder(runs, name, env).details();
    for (final Object[] out : new Object[][] {
        {summary, ".summary.md", true}, {summary, ".summary.tsv", false},
        {details, ".details.md", true}, {details, ".details.tsv", false}}) {
      final Path path = dir.resolve(name + out[1]);
      Files.writeString(path, (Boolean)out[2] ? ((Doc)out[0]).markdown() : ((Doc)out[0]).tsv());
      written.add(path);
      System.out.println("Written " + path);
    }
    return written;
  }

  /**
   * The description of the machine: {@code <name>.env.txt}, or the beginning of {@code <name>.log}
   * as written by {@link RunBenchmarks}, or nothing.
   */
  private static List<String> environment(Path dir, String name) throws IOException {
    final Path envFile = dir.resolve(name + ".env.txt"), log = dir.resolve(name + ".log");
    if (Files.exists(envFile)) return Files.readAllLines(envFile);
    if (Files.exists(log))
      try (var lines = Files.lines(log)) {
        final List<String> head = lines.limit(200).toList();
        final int end = head.indexOf(RunBenchmarks.ENV_SEPARATOR);
        if (end > 0) return head.subList(0, end);
      }
    return List.of();
  }

  // ==== The data ===================================================================================================

  /** A metric (primary or secondary) of a benchmark: JMH's score and error and the raw data, per fork per iteration. */
  record Metric(String unit, double score, double error, double[][] raw) {
    static Metric of(JsonObject json) {
      final JsonArray rawData = json.getAsJsonArray("rawData");
      final double[][] raw = new double[rawData == null ? 0 : rawData.size()][];
      for (int f = 0; f < raw.length; f++) {
        final JsonArray iterations = rawData.get(f).getAsJsonArray();
        raw[f] = new double[iterations.size()];
        for (int i = 0; i < raw[f].length; i++)
          raw[f][i] = iterations.get(i).getAsDouble();
      }
      final JsonElement error = json.get("scoreError");
      return new Metric(json.get("scoreUnit").getAsString(), json.get("score").getAsDouble(),
                        error == null || !error.isJsonPrimitive() ? Double.NaN : parseDouble(error), raw);
    }

    double[] forkMeans() {
      return Arrays.stream(raw).mapToDouble(r -> Arrays.stream(r).average().orElse(Double.NaN)).toArray();
    }

    Stats stats()     { return Stats.of(forkMeans()); }
    double median()   { return Stats.median(forkMeans()); }
  }

  private static double parseDouble(JsonElement e) {
    try {
      return e.getAsDouble();
    } catch (final NumberFormatException ex) {   // "NaN" for a single fork with a single iteration
      return Double.NaN;
    }
  }

  /** The results of one benchmark with one combination of parameters. */
  record Run(String name, String param, JsonObject json, Metric primary, Map<String, Metric> secondary) {
    Metric metric(String metricName) { return metricName == null ? primary : secondary.get(metricName); }
    String key()                    { return Runs.key(name, param); }
    /** The class name, e.g. {@code LargeArrayBench.Size4M} for {@code LargeArrayBench.Size4M.add_instance} */
    String className()              { return name.substring(0, name.lastIndexOf('.')); }
  }

  /** All the results of the file, by the name of the benchmark (without the package) and its parameter. */
  static final class Runs {
    final Map<String, Run> all = new LinkedHashMap<>();
    final Set<String> used = new LinkedHashSet<>();

    static Runs load(Path file) throws IOException {
      final Runs runs = new Runs();
      try (Reader reader = Files.newBufferedReader(file)) {
        for (final JsonElement element : JsonParser.parseReader(reader).getAsJsonArray()) {
          final Run run = parse(element.getAsJsonObject());
          runs.all.put(run.key(), run);
        }
      }
      return runs;
    }

    private static Run parse(JsonObject json) {
      final String[] parts = json.get("benchmark").getAsString().split("\\.");
      int first = 0;     // Drop the package: keep the name from the first class name on
      while (first < parts.length - 2 && !Character.isUpperCase(parts[first].charAt(0))) first++;
      final String name = String.join(".", Arrays.copyOfRange(parts, first, parts.length));
      String param = null;
      if (json.has("params"))
        param = json.getAsJsonObject("params").entrySet().stream()
            .map(e -> e.getValue().getAsString()).collect(Collectors.joining(", "));
      final Map<String, Metric> secondary = new LinkedHashMap<>();
      final JsonObject sec = json.getAsJsonObject("secondaryMetrics");
      if (sec != null)
        for (final Map.Entry<String, JsonElement> e : sec.entrySet())
          secondary.put(e.getKey(), Metric.of(e.getValue().getAsJsonObject()));
      return new Run(name, param, json, Metric.of(json.getAsJsonObject("primaryMetric")), secondary);
    }

    static String key(String name, String param) {
      return param == null ? name : name + " [" + param + "]";
    }

    /** The run of the given benchmark with the given parameter value (or null); marks it as used in a table. */
    Run get(String name, String param) {
      final Run run = all.get(key(name, param));
      if (run != null) used.add(run.key());
      return run;
    }

    boolean any(String namePrefix) {
      return all.values().stream().anyMatch(r -> r.name().startsWith(namePrefix));
    }
  }

  /** Statistics over the forks: the median, the half-range of the non-outlier forks, the outliers. */
  record Stats(double median, double halfRange, double[] forks, List<Integer> outliers) {
    static Stats of(double[] forks) {
      final double median = median(forks);
      final List<Integer> outliers = new ArrayList<>();
      double min = Double.POSITIVE_INFINITY, max = Double.NEGATIVE_INFINITY;
      int normal = 0;
      for (int i = 0; i < forks.length; i++) {
        if (median != 0 && Math.abs(forks[i] - median) / Math.abs(median) * 100 > OUTLIER_PERCENT) {
          outliers.add(i);
        } else {
          min = Math.min(min, forks[i]);
          max = Math.max(max, forks[i]);
          normal++;
        }
      }
      return new Stats(median, normal >= 2 ? (max - min) / 2 : Double.NaN, forks, outliers);
    }

    static double median(double[] values) {
      if (values.length == 0) return Double.NaN;
      final double[] sorted = values.clone();
      Arrays.sort(sorted);
      final int n = sorted.length;
      return n % 2 == 1 ? sorted[n / 2] : (sorted[n / 2 - 1] + sorted[n / 2]) / 2;
    }

    /** E.g. "fork 2 of 3: 236 (+231%)" */
    String describeOutliers(String unit) {
      return outliers.stream()
          .map(i -> String.format("fork %d of %d: %s %s (%+.0f%%)", i + 1, forks.length, fmt(forks[i]), unit,
                                  (forks[i] - median) / median * 100))
          .collect(Collectors.joining("; "));
    }
  }

  // ==== Formatting of numbers =======================================================================================

  /** The number of decimals giving 3 significant digits at least: 1.23, 12.3, 123, 1234 */
  private static int decimals(double v) {
    final double a = Math.abs(v);
    return a == 0 || a >= 100 ? 0 : a >= 10 ? 1 : a >= 1 ? 2 : 3;
  }

  static String fmt(double v) {
    return Double.isNaN(v) ? "" : String.format("%." + decimals(v) + "f", v);
  }

  /** Formats the error with the same number of decimals as the value it belongs to */
  static String fmtError(double error, double value) {
    return Double.isNaN(error) ? "" : String.format("%." + decimals(value) + "f", error);
  }

  /** Two significant digits at least: 65, 7.6, 0.61, 0.061 */
  static String fmtRatio(double r) {
    if (Double.isNaN(r) || Double.isInfinite(r)) return "";
    final double a = Math.abs(r);
    return String.format(a >= 10 ? "%.0f" : a >= 1 ? "%.1f" : a >= 0.1 ? "%.2f" : "%.3f", r);
  }

  static String fmtBytes(double v) {
    return Double.isNaN(v) ? "" : String.format("%.0f", v);
  }

  // ==== The document model: headings, text, tables; rendered as Markdown or as TSV ================================

  /** A column of a table. {@code error}: has a {@code ±} part; {@code mark}: may have a mark ({@code *}). */
  record Column(String group, String name, boolean error, boolean mark) {
    static Column plain(String name)                { return new Column("", name, false, false); }
    String title()                                  { return group.isEmpty() ? name : group + ", " + name; }
  }

  record Cell(String value, String error, String mark) {
    static final Cell EMPTY = new Cell("", "", "");
    static Cell of(String value)                    { return new Cell(value, "", ""); }

    String markdown() {
      final StringBuilder sb = new StringBuilder(value);
      if (!error.isEmpty()) sb.append(" ±").append(error);
      if (!mark.isEmpty())  sb.append(' ').append(mark);
      return sb.toString();
    }
  }

  static final class Table {
    final String title, labelHeader;
    final List<Column> columns = new ArrayList<>();
    final List<String> labels = new ArrayList<>();
    final List<List<Cell>> rows = new ArrayList<>();
    final List<String> notes = new ArrayList<>();

    Table(String title, String labelHeader) {
      this.title = title;
      this.labelHeader = labelHeader;
    }

    void addRow(String label, List<Cell> cells) {
      labels.add(label);
      rows.add(cells);
    }

    boolean isEmpty() { return rows.isEmpty(); }
  }

  record Heading(int level, String text) {}
  record Text(String text) {}
  record Pre(List<String> lines) {}

  static final class Doc {
    final List<Object> parts = new ArrayList<>();

    void heading(int level, String text)  { parts.add(new Heading(level, text)); }
    void text(String text)                { parts.add(new Text(text)); }
    void pre(List<String> lines)          { if (!lines.isEmpty()) parts.add(new Pre(lines)); }
    void table(Table table)               { if (table != null && !table.isEmpty()) parts.add(table); }

    String markdown() {
      final StringBuilder sb = new StringBuilder();
      for (final Object part : parts) {
        if (part instanceof Heading h)    sb.append("#".repeat(h.level())).append(' ').append(h.text()).append("\n\n");
        else if (part instanceof Text t)  sb.append(t.text()).append("\n\n");
        else if (part instanceof Pre p)   sb.append("```\n").append(String.join("\n", p.lines())).append("\n```\n\n");
        else if (part instanceof Table t) markdownTable(sb, t);
      }
      return sb.toString();
    }

    private static void markdownTable(StringBuilder sb, Table t) {
      if (!t.title.isEmpty()) sb.append("**").append(t.title).append("**\n\n");
      final int n = t.columns.size() + 1;
      final List<String[]> lines = new ArrayList<>();
      final String[] header = new String[n];
      header[0] = t.labelHeader;
      for (int c = 1; c < n; c++) header[c] = t.columns.get(c - 1).title();
      lines.add(header);
      for (int r = 0; r < t.rows.size(); r++) {
        final String[] line = new String[n];
        line[0] = t.labels.get(r);
        for (int c = 1; c < n; c++) line[c] = t.rows.get(r).get(c - 1).markdown();
        lines.add(line);
      }
      final int[] width = new int[n];
      for (final String[] line : lines)
        for (int c = 0; c < n; c++) width[c] = Math.max(Math.max(width[c], line[c].length()), 3);
      appendMdLine(sb, lines.get(0), width);
      sb.append('|');
      for (int c = 0; c < n; c++)
        sb.append(' ').append(c == 0 ? "-".repeat(width[c]) : "-".repeat(width[c] - 1) + ":").append(" |");
      sb.append('\n');
      for (int r = 1; r < lines.size(); r++) appendMdLine(sb, lines.get(r), width);
      sb.append('\n');
      for (final String note : t.notes)    // "\*": not a list item
        sb.append(note.startsWith("*") ? "\\" + note : note).append("  \n");
      if (!t.notes.isEmpty()) sb.append('\n');
    }

    private static void appendMdLine(StringBuilder sb, String[] line, int[] width) {
      sb.append('|');
      for (int c = 0; c < line.length; c++) {
        final String pad = " ".repeat(width[c] - line[c].length());
        sb.append(' ').append(c == 0 ? line[c] + pad : pad + line[c]).append(" |");
      }
      sb.append('\n');
    }

    String tsv() {
      final StringBuilder sb = new StringBuilder();
      for (final Object part : parts) {
        if (part instanceof Heading h)    sb.append(h.text()).append("\n\n");
        else if (part instanceof Text t)  sb.append(t.text().replace("**", "").replace("`", "")).append("\n\n");
        else if (part instanceof Pre p)   sb.append(String.join("\n", p.lines())).append("\n\n");
        else if (part instanceof Table t) tsvTable(sb, t);
      }
      return sb.toString();
    }

    /** Each column takes 1 to 3 spreadsheet columns: the value, the error (±), the mark (*). */
    private static void tsvTable(StringBuilder sb, Table t) {
      if (!t.title.isEmpty()) sb.append(t.title).append('\n');
      final boolean groups = t.columns.stream().anyMatch(c -> !c.group().isEmpty());
      if (groups) {
        final List<String> line = new ArrayList<>(List.of(""));
        String previous = null;
        for (final Column c : t.columns) {
          line.add(c.group().equals(previous) ? "" : c.group());
          previous = c.group();
          if (c.error()) line.add("");
          if (c.mark()) line.add("");
        }
        sb.append(String.join("\t", line)).append('\n');
      }
      final List<String> header = new ArrayList<>(List.of(t.labelHeader));
      for (final Column c : t.columns) {
        header.add(groups ? c.name() : c.title());
        if (c.error()) header.add("±");
        if (c.mark()) header.add("");
      }
      sb.append(String.join("\t", header)).append('\n');
      for (int r = 0; r < t.rows.size(); r++) {
        final List<String> line = new ArrayList<>(List.of(t.labels.get(r)));
        for (int c = 0; c < t.columns.size(); c++) {
          final Cell cell = t.rows.get(r).get(c);
          line.add(cell.value());
          if (t.columns.get(c).error()) line.add(cell.error());
          if (t.columns.get(c).mark()) line.add(cell.mark());
        }
        sb.append(String.join("\t", line)).append('\n');
      }
      for (final String note : t.notes) sb.append(note).append('\n');
      sb.append('\n');
    }
  }

  // ==== What goes into the tables ==================================================================================

  private static final String[] ARITHMETIC_OPS = {"add", "subtract", "multiply", "divide", "sqrt"};
  private static final String[] ARRAY_OPS = {"add", "subtract", "multiply", "divide"};
  private static final String[] DATA_SETS = {"NORMAL", "WIDE_EXP", "SUBNORMAL", "SUBNORMAL_MIXED"};
  /** Not a data set, but the {@code NORMAL} one, with the operands shuffled, see {@link QuadShuffledBench} */
  private static final String SHUFFLED = "NORMAL, shuffled";
  /** The benchmarks of QuadValue, on shuffled operands only; absent in the results of Quadruple before 1.4.0 */
  private static final String QUAD_VALUE = "QuadValueShuffledBench";

  /** Conversions: the label, the Quadruple benchmark, its BigDecimal counterpart (or null). */
  private static final String[][] CONVERSIONS = {
      {"assign(long)",                          "ConversionBench.assign_long",
                                                "BigDecimalConversionBench.valueOf_long"},
      {"assign(double)",                        "ConversionBench.assign_double",
                                                "BigDecimalConversionBench.new_double"},
      {"assign(double), subnormal",             "ConversionBench.assign_doubleSubnormal", null},
      {"assign(BigDecimal), ~100 digits",       "ConversionBench.assign_BigDecimalLong", null},
      {"assign(BigDecimal), up to 19 digits",   "ConversionBench.assign_BigDecimalShort", null},
      {"doubleValue()",                         "ConversionBench.doubleValue",
                                                "BigDecimalConversionBench.doubleValue"},
      {"bigDecimalValue()",                     "ConversionBench.bigDecimalValue", null},
      {"toString()",                            "ConversionBench.toString",
                                                "BigDecimalConversionBench.toString"},
  };
  private static final String CONVERSION_NOTE = "BigDecimal counterparts: assign(long) -- BigDecimal.valueOf(long); "
      + "assign(double) -- new BigDecimal(double, MathContext(38)); doubleValue(), toString() -- "
      + "the same methods of BigDecimal, on values rounded to 38 digits.";

  /** String sets: the set, its label; the summary shows only the ones of the mantissa lengths 20, 40, 80. */
  private static final String[][] STRING_SETS = {
      {"SHORT",     "short, 1..9 digits"},
      {"DIGITS_20", "20 digits"},
      {"FULL",      "40 digits"},
      {"DIGITS_80", "80 digits"},
      {"LONG",      "60..100 digits"},
      {"BIG_EXP",   "40 digits, big exponents"},
      {"SUBNORMAL", "40 digits, subnormal"},
      {"INTEGER",   "integers, 1..38 digits"},
      {"SPECIAL",   "special values (NaN etc.)"},
  };
  private static final Set<String> SUMMARY_STRING_SETS = Set.of("DIGITS_20", "FULL", "DIGITS_80");

  private static final String QUAD_PARSE = "ParseBench.assign_String", BD_PARSE = "BigDecimalParseBench.new_String";

  /** A row of a comparison table: the label and the runs for the columns (some may be null). */
  record RowSpec(String label, Run[] runs) {
    boolean isEmpty() { return Arrays.stream(runs).allMatch(Objects::isNull); }
  }

  /** A block of the large-array benchmarks: a nested class like {@code Size8M_Heap5G}. */
  record Block(String className, String sizeLabel, long size, String heap, long heapBytes, boolean defaultHeap) {}

  private static final Pattern SIZE_CLASS = Pattern.compile("LargeArrayBench\\.Size(\\d+)([KM])(_Heap\\w+)?");

  static final class Builder {
    final Runs runs;
    final String name;
    final List<String> env;

    Builder(Runs runs, String name, List<String> env) {
      this.runs = runs;
      this.name = name;
      this.env = env;
    }

    // ---- Header ----

    private void header(Doc doc, String kind) {
      final Matcher m = Pattern.compile("^([^_]+)_").matcher(name);
      doc.heading(1, (m.find() ? "Quadruple " + m.group(1) + " benchmarks: " : "Benchmarks: ") + kind);
      doc.text("Source: `" + name + ".json`");
      doc.pre(env);
      final JsonObject any = runs.all.values().iterator().next().json();
      doc.text(String.format("JMH %s, JDK %s (%s %s)", any.get("jmhVersion").getAsString(),
          any.get("jdkVersion").getAsString(), any.get("vmName").getAsString(), any.get("vmVersion").getAsString()));
      final Map<String, String> settings = new LinkedHashMap<>();
      for (final Run r : runs.all.values()) {
        final JsonObject j = r.json();
        settings.putIfAbsent(r.className(), String.format("%d forks, warmup %d × %s, measurement %d × %s, %s",
            j.get("forks").getAsInt(), j.get("warmupIterations").getAsInt(), j.get("warmupTime").getAsString(),
            j.get("measurementIterations").getAsInt(), j.get("measurementTime").getAsString(),
            String.join(" ", stringList(j.getAsJsonArray("jvmArgs")))));
      }
      doc.text("JMH settings:\n\n" + settings.entrySet().stream()
          .map(e -> "- " + e.getKey() + ": " + e.getValue()).collect(Collectors.joining("\n")));
    }

    private void howToRead(Doc doc, boolean summary) {
      final List<String> items = new ArrayList<>(List.of(
          "Times are in nanoseconds per operation. A value is the median of the mean times of the forks "
              + "(separate runs of the JVM).",
          "± is the half-range of the fork means, (max - min) / 2: how much the value may differ from run to run.",
          String.format("A fork whose mean differs from the median by more than %.0f%% is an outlier "
              + "(e.g. the JIT compiled the code differently in that run): it is not included in ±, "
              + "the value is marked with *, and the fork is listed below the table.", OUTLIER_PERCENT)));
      if (summary) {
        items.add("BD/Q is the time of BigDecimal divided by the time of Quadruple (of its instance form "
            + "for arithmetic): how many times Quadruple is faster.");
        items.add("Arithmetic and conversions use the NORMAL data set only; all the data sets are in the details.");
        if (runs.any("QuadShuffledBench"))
          items.add("Operands repeated: the same 4096 pairs over and over, the branch predictor of the CPU memorizes them. "
              + "Operands shuffled: the pairs are always new, as in most of real calculations.");
      }
      if (runs.any("LargeArrayBench") && runs.all.values().stream().anyMatch(r -> r.metric(CPU) != null))
        items.add("Large arrays: clock is the wall-clock time; total CPU is the CPU time of all the threads "
            + "of the JVM, including the garbage collector, i.e. clock × the number of busy cores.");
      doc.text("How to read:\n\n" + items.stream().map(s -> "- " + s).collect(Collectors.joining("\n")));
    }

    // ---- Summary ----

    Doc summary() {
      final Doc doc = new Doc();
      header(doc, "summary");
      howToRead(doc, true);

      final List<RowSpec> arithmetic = arithmeticRows("NORMAL", false);
      final List<RowSpec> shuffled = arithmeticRows(SHUFFLED, false);
      final String arithTitle = shuffled.isEmpty() ? "Arithmetic" : "Arithmetic, operands repeated";
      final List<RowSpec> conversions = conversionRows();
      final List<RowSpec> parsing = parseRows(true);
      final String[] arithCols = arithmeticColumns("NORMAL"), shuffledCols = arithmeticColumns(SHUFFLED);
      final String[] convCols = {"Quadruple", "BigDecimal"};

      if (!arithmetic.isEmpty() || !shuffled.isEmpty() || !conversions.isEmpty() || !parsing.isEmpty()) {
        doc.heading(2, "Time, ns/op");
        doc.table(timeTable(arithTitle, "Operation", arithCols, arithmetic));
        doc.table(timeTable("Arithmetic, operands shuffled", "Operation", shuffledCols, shuffled));
        final Table conv = timeTable("Conversions", "Operation", convCols, conversions);
        if (conv != null) conv.notes.add(CONVERSION_NOTE);
        doc.table(conv);
        doc.table(timeTable("Parsing: assign(String) / new BigDecimal(String, MathContext(38))",
            "Mantissa", convCols, parsing));

        final Table[] alloc = {
            arithmetic.isEmpty() || hasQuadValue() ? allocTable("Arithmetic", "Operation", shuffledCols, shuffled)
                                                   : allocTable("Arithmetic", "Operation", arithCols, arithmetic),
            allocTable("Conversions", "Operation", convCols, conversions),
            allocTable("Parsing", "Mantissa", convCols, parsing)};
        if (Arrays.stream(alloc).anyMatch(Objects::nonNull)) {
          doc.heading(2, "Memory allocated on the heap, bytes/op");
          for (final Table t : alloc) doc.table(t);
        }
      }

      final List<Block> blocks = blocks();
      if (!blocks.isEmpty()) {
        doc.heading(2, "Arithmetic over large arrays, ns/op");
        for (final Block b : blocks)
          if (b.defaultHeap()) doc.table(arrayTable(b));
        blocks.stream().map(Block::sizeLabel).distinct().forEach(size -> {
          final List<Block> heaps = blocks.stream().filter(b -> b.sizeLabel().equals(size)).toList();
          if (heaps.size() > 1) doc.table(heapTable(size, heaps));
        });
      }
      markAllKnown();
      otherRuns(doc);
      return doc;
    }

    /** Marks as used all the runs that go into the detailed tables, so that only unknown ones go to "Other". */
    private void markAllKnown() {
      for (final String dataSet : DATA_SETS) arithmeticRows(dataSet, true);
      arithmeticRows(SHUFFLED, false);
      parseRows(false);
      for (final Block b : blocks())
        for (final String op : ARRAY_OPS)
          for (final String[] f : FORMS) arrayRun(b, op, f[0]);
    }

    private boolean hasQuadValue() { return runs.any(QUAD_VALUE); }

    /** The columns of the tables of arithmetic, corresponding to the runs in {@link #arithmeticRows} */
    private String[] arithmeticColumns(String dataSet) {
      return dataSet.equals(SHUFFLED) && hasQuadValue() ?
          new String[] {"Quad. instance", "Quad. static", "QuadValue", "BigDecimal"} :
          new String[] {"Quad. instance", "Quad. static", "BigDecimal"};
    }

    private List<RowSpec> arithmeticRows(String dataSet, boolean withAssign) {
      final List<RowSpec> rows = new ArrayList<>();
      final boolean shuffled = dataSet.equals(SHUFFLED);
      final String quad = shuffled ? "QuadShuffledBench." : "QuadArithmeticBench.";
      final String bigDecimal = shuffled ? "BigDecimalShuffledBench." : "BigDecimalArithmeticBench.";
      final String param = shuffled ? null : dataSet;
      if (withAssign && !shuffled)
        rows.add(new RowSpec("assign (copy)",
            new Run[] {runs.get("QuadArithmeticBench.assign", dataSet), null, null}));
      for (final String op : ARITHMETIC_OPS) {
        final List<Run> row = new ArrayList<>();
        row.add(runs.get(quad + op + "_instance", param));
        row.add(runs.get(quad + op + "_static", param));
        if (shuffled && hasQuadValue())
          row.add(runs.get(QUAD_VALUE + "." + op, null));
        row.add(runs.get(bigDecimal + op, param));
        rows.add(new RowSpec(op, row.toArray(new Run[0])));
      }
      rows.removeIf(RowSpec::isEmpty);
      return rows;
    }

    private List<RowSpec> conversionRows() {
      final List<RowSpec> rows = new ArrayList<>();
      for (final String[] c : CONVERSIONS)
        rows.add(new RowSpec(c[0], new Run[] {runs.get(c[1], null), c[2] == null ? null : runs.get(c[2], null)}));
      rows.removeIf(RowSpec::isEmpty);
      return rows;
    }

    private List<RowSpec> parseRows(boolean summaryOnly) {
      final List<RowSpec> rows = new ArrayList<>();
      for (final String[] s : STRING_SETS)
        if (!summaryOnly || SUMMARY_STRING_SETS.contains(s[0]))
          rows.add(new RowSpec(s[1], new Run[] {runs.get(QUAD_PARSE, s[0]), runs.get(BD_PARSE, s[0])}));
      rows.removeIf(RowSpec::isEmpty);
      return rows;
    }

    /** Median ± half-range, with the BD/Q ratio (the last column / the first one). */
    private Table timeTable(String title, String labelHeader, String[] columns, List<RowSpec> rows) {
      if (rows.isEmpty()) return null;
      final Table t = new Table(title, labelHeader);
      for (final String c : columns) t.columns.add(new Column("", c, true, true));
      t.columns.add(Column.plain("BD/Q"));
      for (final RowSpec row : rows) {
        final List<Cell> cells = new ArrayList<>();
        for (int c = 0; c < columns.length; c++)
          cells.add(timeCell(row.runs()[c], null, true, t, row.label() + ", " + columns[c]));
        final Run q = row.runs()[0], bd = row.runs()[columns.length - 1];
        cells.add(Cell.of(q == null || bd == null ? "" : fmtRatio(bd.primary().median() / q.primary().median())));
        t.addRow(row.label(), cells);
      }
      return t;
    }

    /** A cell with the median over forks, the ± (if {@code withError}) and the outlier mark with a note. */
    private static Cell timeCell(Run run, String metricName, boolean withError, Table t, String where) {
      if (run == null) return Cell.of("—");
      final Metric metric = run.metric(metricName);
      if (metric == null) return Cell.EMPTY;
      final Stats s = metric.stats();
      String mark = "";
      if (!s.outliers().isEmpty()) {
        mark = "*";
        t.notes.add("* " + where + ": " + s.describeOutliers(metric.unit()));
      }
      return new Cell(fmt(s.median()), withError ? fmtError(s.halfRange(), s.median()) : "", mark);
    }

    private Table allocTable(String title, String labelHeader, String[] columns, List<RowSpec> rows) {
      final boolean any = rows.stream().flatMap(r -> Arrays.stream(r.runs()))
          .anyMatch(r -> r != null && r.metric(ALLOC) != null);
      if (!any) return null;
      final Table t = new Table(title, labelHeader);
      for (final String c : columns) t.columns.add(Column.plain(c));
      for (final RowSpec row : rows)
        t.addRow(row.label(), Arrays.stream(row.runs()).map(r ->
            r == null ? Cell.of("—") : r.metric(ALLOC) == null ? Cell.EMPTY : Cell.of(fmtBytes(r.metric(ALLOC).median())))
            .toList());
      return t;
    }

    private List<Block> blocks() {
      final Map<String, Block> blocks = new LinkedHashMap<>();
      for (final Run r : runs.all.values()) {
        final Matcher m = SIZE_CLASS.matcher(r.className());
        if (!m.matches() || blocks.containsKey(r.className())) continue;
        final long size = Long.parseLong(m.group(1)) * (m.group(2).equals("K") ? 1024 : 1024 * 1024);
        final long heapBytes = heapBytes(stringList(r.json().getAsJsonArray("jvmArgs")));
        blocks.put(r.className(), new Block(r.className(), m.group(1) + m.group(2), size,
            heapBytes > 0 ? heapBytes / (1L << 30) + " GB" : "default", heapBytes, m.group(3) == null));
      }
      final List<Block> result = new ArrayList<>(blocks.values());
      result.sort(Comparator.comparingLong(Block::size).thenComparing(Comparator.comparingLong(Block::heapBytes).reversed()));
      return result;
    }

    private static long heapBytes(List<String> jvmArgs) {
      long result = -1;
      for (final String arg : jvmArgs) {
        final Matcher m = Pattern.compile("-Xmx(\\d+)([kKmMgG]?)").matcher(arg);
        if (m.matches())
          result = Long.parseLong(m.group(1)) * switch (m.group(2).toLowerCase()) {
            case "k" -> 1L << 10; case "m" -> 1L << 20; case "g" -> 1L << 30; default -> 1L; };
      }
      return result;
    }

    private Run arrayRun(Block b, String op, String form) {
      return runs.get(b.className() + "." + op + "_" + form, null);
    }

    private boolean hasCpu(List<Block> blocks) {
      return runs.all.values().stream()
          .anyMatch(r -> blocks.stream().anyMatch(b -> r.className().equals(b.className())) && r.metric(CPU) != null);
    }

    private static final String[][] FORMS = {{"instance", "Quad. instance"}, {"static", "Quad. static"},
                                             {"BigDecimal", "BigDecimal"}};

    private Table arrayTable(Block b) {
      final boolean cpu = hasCpu(List.of(b));
      final Table t = new Table(String.format("%s elements (heap %s)", b.sizeLabel(), b.heap()), "Operation");
      for (final String[] f : FORMS) {
        t.columns.add(new Column(f[1], "clock", false, true));
        if (cpu) t.columns.add(new Column(f[1], "total CPU", false, false));
      }
      t.columns.add(new Column("BD/Q", "clock", false, false));
      if (cpu) t.columns.add(new Column("BD/Q", "total CPU", false, false));
      for (final String op : ARRAY_OPS) {
        final Run[] r = {arrayRun(b, op, "instance"), arrayRun(b, op, "static"), arrayRun(b, op, "BigDecimal")};
        if (Arrays.stream(r).allMatch(Objects::isNull)) continue;
        final List<Cell> cells = new ArrayList<>();
        for (int i = 0; i < FORMS.length; i++) {
          cells.add(timeCell(r[i], null, false, t, op + ", " + FORMS[i][1]));
          if (cpu) cells.add(r[i] == null || r[i].metric(CPU) == null ? Cell.of("—") : Cell.of(fmt(r[i].metric(CPU).median())));
        }
        cells.add(Cell.of(ratio(r[2], r[0], null)));
        if (cpu) cells.add(Cell.of(ratio(r[2], r[0], CPU)));
        t.addRow(op, cells);
      }
      return t;
    }

    private static String ratio(Run num, Run den, String metricName) {
      if (num == null || den == null || num.metric(metricName) == null || den.metric(metricName) == null) return "";
      return fmtRatio(num.metric(metricName).median() / den.metric(metricName).median());
    }

    /** BigDecimal on arrays of the same size with different heaps. */
    private Table heapTable(String size, List<Block> heaps) {
      final boolean cpu = hasCpu(heaps);
      final Table t = new Table(String.format("BigDecimal on %s elements with different heap sizes", size), "Operation");
      for (final Block b : heaps) {
        t.columns.add(new Column("heap " + b.heap(), "clock", false, true));
        if (cpu) t.columns.add(new Column("heap " + b.heap(), "total CPU", false, false));
      }
      for (final String op : ARRAY_OPS) {
        final List<Cell> cells = new ArrayList<>();
        boolean any = false;
        for (final Block b : heaps) {
          final Run r = arrayRun(b, op, "BigDecimal");
          any |= r != null;
          cells.add(timeCell(r, null, false, t, op + ", heap " + b.heap()));
          if (cpu) cells.add(r == null || r.metric(CPU) == null ? Cell.of("—") : Cell.of(fmt(r.metric(CPU).median())));
        }
        if (any) t.addRow(op, cells);
      }
      return t;
    }

    /** Benchmarks not shown in any other table: just the median ± half-range. */
    private void otherRuns(Doc doc) {
      final List<Run> other = runs.all.values().stream().filter(r -> !runs.used.contains(r.key())).toList();
      if (other.isEmpty()) return;
      doc.heading(2, "Other benchmarks");
      final Table t = new Table("", "Benchmark");
      t.columns.add(new Column("", "Score", true, true));
      t.columns.add(Column.plain("Unit"));
      for (final Run r : other)
        t.addRow(r.key(), List.of(timeCell(r, null, true, t, r.key()), Cell.of(r.primary().unit())));
      doc.table(t);
    }

    // ---- Details ----

    /** A column of the detailed tables: a metric of a run. */
    record Series(String name, Run run, String metric) {}

    Doc details() {
      final Doc doc = new Doc();
      header(doc, "details");
      howToRead(doc, false);
      final String[] convCols = {"Quadruple", "BigDecimal"};
      final String[][] extras = {{"Allocated, bytes/op", ALLOC}, {"CPU frequency, MHz", FREQ},
                                 {"CPU temperature, °C", TEMP}};

      final List<String> dataSets = new ArrayList<>(List.of(DATA_SETS));
      dataSets.add(1, SHUFFLED);
      for (final String dataSet : dataSets) {
        final List<RowSpec> rows = arithmeticRows(dataSet, true);
        if (rows.isEmpty()) continue;
        doc.heading(2, "Arithmetic, " + dataSet);
        for (final RowSpec row : rows)
          forkDetails(doc, row.label() + " (" + dataSet + ")", series(arithmeticColumns(dataSet), row.runs()), extras);
      }
      final List<RowSpec> conversions = conversionRows();
      if (!conversions.isEmpty()) {
        doc.heading(2, "Conversions");
        doc.text(CONVERSION_NOTE);
        for (final RowSpec row : conversions)
          forkDetails(doc, row.label(), series(convCols, row.runs()), extras);
      }
      final List<RowSpec> parsing = parseRows(false);
      if (!parsing.isEmpty()) {
        doc.heading(2, "Parsing: assign(String) / new BigDecimal(String, MathContext(38))");
        for (final RowSpec row : parsing)
          forkDetails(doc, "Parsing, " + row.label(), series(convCols, row.runs()), extras);
      }

      final String[][] arrayExtras = {{"Busy cores", CORES}, {"GC pauses, ns/op", PAUSE}, {"Allocated, bytes/op", ALLOC},
                                      {"CPU frequency, MHz", FREQ}, {"CPU temperature, °C", TEMP}};
      for (final Block b : blocks()) {
        doc.heading(2, String.format("Large arrays: %s elements, heap %s", b.sizeLabel(), b.heap()));
        for (final String op : ARRAY_OPS) {
          final List<Series> series = new ArrayList<>();
          for (final String[] f : FORMS) {
            final Run r = arrayRun(b, op, f[0]);
            if (r == null) continue;
            series.add(new Series(f[1] + ", clock", r, null));
            if (r.metric(CPU) != null) series.add(new Series(f[1] + ", total CPU", r, CPU));
          }
          if (!series.isEmpty())
            forkDetails(doc, String.format("%s (%s, heap %s)", op, b.sizeLabel(), b.heap()), series, arrayExtras);
        }
      }

      final List<Run> other = runs.all.values().stream().filter(r -> !runs.used.contains(r.key())).toList();
      if (!other.isEmpty()) {
        doc.heading(2, "Other benchmarks");
        for (final Run r : other)
          forkDetails(doc, r.key(), List.of(new Series("Score, " + r.primary().unit(), r, null)), extras);
      }
      return doc;
    }

    private static List<Series> series(String[] columns, Run[] runs) {
      final List<Series> result = new ArrayList<>();
      for (int i = 0; i < columns.length; i++)
        if (runs[i] != null) result.add(new Series(columns[i], runs[i], null));
      return result;
    }

    /**
     * A table per fork (every iteration, mean, min, max), then a table over all forks:
     * the median, ±, the outliers, JMH's score and error, and the given extra metrics of the runs.
     */
    private static void forkDetails(Doc doc, String title, List<Series> series, String[][] extras) {
      doc.heading(3, title);
      final List<Metric> metrics = series.stream().map(s -> s.run().metric(s.metric())).toList();
      final int forks = metrics.stream().mapToInt(m -> m.raw().length).max().orElse(0);
      for (int f = 0; f < forks; f++) {
        final Table t = new Table("Fork " + (f + 1), "");
        series.forEach(s -> t.columns.add(Column.plain(s.name())));
        final int fork = f;
        final int iterations = metrics.stream().mapToInt(m -> fork < m.raw().length ? m.raw()[fork].length : 0)
            .max().orElse(0);
        for (int i = 0; i < iterations; i++) {
          final int it = i;
          t.addRow("Iteration " + (i + 1), metrics.stream().map(m ->
              fork < m.raw().length && it < m.raw()[fork].length ? Cell.of(fmt(m.raw()[fork][it])) : Cell.EMPTY).toList());
        }
        t.addRow("Mean", forkStat(metrics, f, s -> Arrays.stream(s).average().orElse(Double.NaN)));
        t.addRow("Min", forkStat(metrics, f, s -> Arrays.stream(s).min().orElse(Double.NaN)));
        t.addRow("Max", forkStat(metrics, f, s -> Arrays.stream(s).max().orElse(Double.NaN)));
        doc.table(t);
      }

      final Table t = new Table("All forks", "");
      series.forEach(s -> t.columns.add(Column.plain(s.name())));
      final List<Stats> stats = metrics.stream().map(Metric::stats).toList();
      t.addRow("Median of forks", stats.stream().map(s -> Cell.of(fmt(s.median()))).toList());
      t.addRow("± (half-range)", stats.stream().map(s -> Cell.of(fmtError(s.halfRange(), s.median()))).toList());
      t.addRow("Outlier forks", stats.stream().map(s -> Cell.of(s.outliers().stream()
          .map(i -> (i + 1) + " (" + fmt(s.forks()[i]) + ")").collect(Collectors.joining(", ")))).toList());
      t.addRow("JMH: mean", metrics.stream().map(m -> Cell.of(fmt(m.score()))).toList());
      t.addRow("JMH: error (99.9%)", metrics.stream().map(m -> Cell.of(fmtError(m.error(), m.score()))).toList());
      for (final String[] extra : extras) {
        final List<Cell> cells = series.stream().map(s -> {
          final Metric m = s.metric() == null ? s.run().metric(extra[1]) : null;   // Only under the primary metric
          return m == null ? Cell.EMPTY : Cell.of(extra[1].equals(ALLOC) ? fmtBytes(m.median()) : fmt(m.median()));
        }).toList();
        if (cells.stream().anyMatch(c -> !c.value().isEmpty())) t.addRow(extra[0], cells);
      }
      doc.table(t);
    }

    private static List<Cell> forkStat(List<Metric> metrics, int fork,
                                       java.util.function.ToDoubleFunction<double[]> stat) {
      return metrics.stream().map(m -> fork < m.raw().length ? Cell.of(fmt(stat.applyAsDouble(m.raw()[fork])))
                                                             : Cell.EMPTY).toList();
    }
  }

  private static List<String> stringList(JsonArray array) {
    final List<String> result = new ArrayList<>();
    if (array != null)
      for (final JsonElement e : array) result.add(e.getAsString());
    return result;
  }

}

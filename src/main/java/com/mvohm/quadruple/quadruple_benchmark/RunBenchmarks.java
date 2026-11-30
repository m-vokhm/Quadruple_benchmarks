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
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Properties;
import java.util.Set;
import java.util.concurrent.TimeUnit;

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
 */
public final class RunBenchmarks {

  /** The lines of the JMH header of each benchmark that describe the environment; kept only when they change. */
  private static final Set<String> ENVIRONMENT_KEYS = Set.of("JMH version", "VM version", "VM invoker", "VM options",
      "Blackhole mode", "Warmup", "Measurement", "Timeout", "Threads", "Benchmark mode");

  /** JMH options without a value; all the others take one. */
  private static final Set<String> OPTIONS_WITHOUT_VALUE = Set.of("-h", "-l", "-lp", "-lrf", "-lprof");

  /** Separates the description of the machine from the JMH output in the log (read by {@link ResultTables}). */
  static final String ENV_SEPARATOR = "=".repeat(100);

  private RunBenchmarks() {}

  public static void main(String... args) throws IOException, InterruptedException {
    Locale.setDefault(Locale.ROOT);
    final ZonedDateTime start = ZonedDateTime.now().truncatedTo(ChronoUnit.SECONDS);
    final String version = quadrupleVersion();
    final Path dir = Path.of(System.getProperty("results.dir", "results"),
                             start.format(DateTimeFormatter.ofPattern("yyyy_MM_dd")));
    Files.createDirectories(dir);
    final String name = version + "_" + label(args) + "_" + start.format(DateTimeFormatter.ofPattern("HHmm"));
    final Path log = dir.resolve(name + ".log"), json = dir.resolve(name + ".json");
    if (Files.exists(log) || Files.exists(json)) {
      System.err.println("Results of a run with the same name already exist: " + dir.resolve(name) + ".*");
      System.exit(1);
    }

    final List<String> env = environment(version, start, args);
    final List<String> command = new ArrayList<>(List.of(
        Path.of(System.getProperty("java.home"), "bin", "java").toString(),
        "-cp", System.getProperty("java.class.path"), "org.openjdk.jmh.Main"));
    command.addAll(List.of(args));
    command.addAll(List.of("-rf", "json", "-rff", json.toString()));

    final int exitCode;
    try (PrintWriter out = new PrintWriter(Files.newBufferedWriter(log), true)) {
      env.forEach(out::println);
      out.println(ENV_SEPARATOR);
      env.forEach(System.out::println);
      System.out.println(ENV_SEPARATOR);
      System.out.println("Log: " + log);
      System.out.println();

      final Process process = new ProcessBuilder(command).redirectErrorStream(true).start();
      final Map<String, String> lastHeader = new HashMap<>();
      try (BufferedReader reader = new BufferedReader(
                new InputStreamReader(process.getInputStream(), StandardCharsets.UTF_8))) {
        String line;
        while ((line = reader.readLine()) != null) {
          System.out.println(line);
          if (!isRepeatedHeader(line, lastHeader)) out.println(line);
        }
      }
      exitCode = process.waitFor();
      final Duration duration = Duration.between(start, ZonedDateTime.now());
      final String finish = String.format("%nFinished: %s, duration %d:%02d:%02d, exit code %d",
          ZonedDateTime.now().truncatedTo(ChronoUnit.SECONDS).toOffsetDateTime(),
          duration.toHours(), duration.toMinutesPart(), duration.toSecondsPart(), exitCode);
      out.println(finish);
      System.out.println(finish);
    }

    if (Files.exists(json)) {
      System.out.println();
      ResultTables.process(json);
    }
    System.exit(exitCode);
  }

  /** Whether the line is a line of the JMH header describing the environment, the same as for the previous benchmark. */
  private static boolean isRepeatedHeader(String line, Map<String, String> lastHeader) {
    if (!line.startsWith("# ")) return false;
    final int colon = line.indexOf(':');
    if (colon < 0) return false;
    final String key = line.substring(2, colon);
    if (!ENVIRONMENT_KEYS.contains(key)) return false;
    return line.equals(lastHeader.put(key, line));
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

  private static List<String> environment(String version, ZonedDateTime start, String[] args) {
    final List<String> env = new ArrayList<>();
    env.add("Quadruple version: " + version);
    env.add("Date: " + start.toOffsetDateTime());
    final List<String> commit = run("git", "rev-parse", "--short", "HEAD");
    if (!commit.isEmpty())
      env.add("Benchmarks commit: " + commit.get(0)
          + (run("git", "status", "--porcelain", "--untracked-files=no").isEmpty() ? "" : " + uncommitted changes"));
    env.add("Run: " + (args.length == 0 ? "all benchmarks" : String.join(" ", args)));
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

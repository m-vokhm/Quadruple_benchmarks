package com.mvohm.quadruple.quadruple_benchmark;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.function.Consumer;

/**
 * Lets the CPU cool down between the benchmarks run by {@link RunBenchmarks}, and detects the slowdown of the CPU
 * in their results (Linux only: uses the sensors read by {@link ThermalProfiler}).
 *
 * <p>Why: a laptop CPU under load reaches its temperature limit within seconds and then lowers its frequency;
 * the hotter its heatsink, the lower the frequency. In a long run, the heatsink warms up and the later benchmarks
 * run slower. Measured on an AMD Ryzen 7 170 laptop: the CPU stays at its limit of 92 °C under load, the frequency
 * of one busy core drifts from 4.6 to 4.2 GHz; a benchmark started at 60 °C ran ~1 % slower than one started
 * at 48 °C, with the idle temperature at 46 °C.
 *
 * <p>So, before each benchmark, the CPU cools down to the same temperature, {@code targets[0]}, whatever the
 * benchmark before it was: then each benchmark starts with the heatsink equally warm. If the CPU slowed down during
 * the benchmark, it is run again after cooling down to {@code targets[1]}, then once more after {@code targets[2]};
 * after the third attempt, the CPU cools down to {@code targets[2]} again. A wait is limited to
 * {@link #MAX_WAIT_SECONDS}. The targets are fixed rather than set relative to the idle temperature of the CPU
 * (as before 2026-12): the idle temperature measured at the start of a run varied from 43.6 to 49.8 °C
 * (it depends on the room and on how hot the laptop is after the previous runs), and so did the targets,
 * i.e. the conditions of the runs to compare.
 *
 * <p>A benchmark runs at most {@code maxForks} forks in a row: in a run of 10 forks (~100 s), the CPU got hotter
 * from fork to fork, and the last forks were 1.5-2 % slower than the first ones (most of the drift is within the first
 * 60 s). More forks are run in groups, by separate JMH runs, with the CPU cooling down to the same target before each
 * group (see {@link RunBenchmarks}).
 *
 * <p>Settings (system properties):
 * <ul>
 * <li>{@code -Dcooling=off} -- no cooling and no retries;
 * <li>{@code -Dcooling.targets=50,48,47} -- the temperatures to cool down to before a benchmark, before its 2nd
 *     attempt and before its 3rd one, °C;
 * <li>{@code -Dcooling.idle=measure} or {@code -Dcooling.idle=<°C>} -- instead of {@code cooling.targets}, set the
 *     targets relative to the idle temperature of the CPU, measured at the start of the run or given:
 *     idle + {@code margins[level]};
 * <li>{@code -Dcooling.margins=5,3,2} -- these margins above the idle temperature, °C;
 * <li>{@code -Dcooling.slowdown=3} -- the slowdown threshold, see {@link #slowForks};
 * <li>{@code -Dcooling.maxForks=4} -- the most forks run in a row;
 * <li>{@code -Dcooling.maxCores=3} -- no retry if the benchmark kept this many cores busy or more, see {@link #maxCores}.
 * </ul>
 */
final class Cooling {

  static final int MAX_WAIT_SECONDS = 300;
  private static final int POLL_MILLIS = 500;

  /** Measuring the idle temperature: it is stable when it has dropped by less than this over the window. */
  private static final double IDLE_STABLE_DROP = 0.5;
  private static final int IDLE_WINDOW_SECONDS = 20;

  /** The idle temperature the targets are set relative to; NaN if the targets are fixed. */
  final double idle;
  /** The temperatures to cool down to: before a benchmark, before its 2nd attempt, before its 3rd one. */
  final double[] targets;
  final double slowdownPercent;
  /** The most forks run in a row. */
  final int maxForks;
  /**
   * No retry for a benchmark that kept this many cores busy or more ({@code cpu.cores} of {@link CpuTimeProfiler},
   * the median over the forks): with 3.5-4 cores busy (the GC of BigDecimal in {@link LargeArrayBench} on 8M
   * elements), the frequency of all the cores drops by load, not by heat, and varies from fork to fork by up to 7 %,
   * unrelated to the times of the forks, so the retries only waste time (12 of the 14 retries in the runs of
   * 2026-12-06/08). With 2-3 busy cores (BigDecimal on 4M and 8M elements with larger heaps) such retries are rare
   * (2 of ~30 combinations, also needless), and are kept: they cost little, and the check still catches a slowdown
   * by heat. Quadruple keeps at most 1.9 cores busy.
   */
  final double maxCores;
  private final Consumer<String> say;
  private double totalWaitSeconds;

  private Cooling(double idle, double[] targets, double slowdownPercent, int maxForks, double maxCores,
                  Consumer<String> say) {
    this.idle = idle;
    this.targets = targets;
    this.slowdownPercent = slowdownPercent;
    this.maxForks = maxForks;
    this.maxCores = maxCores;
    this.say = say;
  }

  /**
   * Cooling with the settings from the system properties, measuring the idle temperature if asked to;
   * {@code null} if it is switched off or the temperature of the CPU cannot be read.
   * The messages go to {@code say}.
   */
  static Cooling create(Consumer<String> say) throws InterruptedException {
    final String mode = System.getProperty("cooling", "on");
    if (mode.equals("off") || mode.equals("false")) return null;
    if (Double.isNaN(ThermalProfiler.temperature())) {
      say.accept("The CPU temperature cannot be read: no cooling between the benchmarks");
      return null;
    }
    final double slowdown = Double.parseDouble(System.getProperty("cooling.slowdown", "3"));
    final int maxForks = Integer.parseInt(System.getProperty("cooling.maxForks", "4"));
    if (maxForks < 1) throw new IllegalArgumentException("cooling.maxForks must be at least 1");
    final double maxCores = Double.parseDouble(System.getProperty("cooling.maxCores", "3"));
    final String idleProperty = System.getProperty("cooling.idle");
    if (idleProperty == null)
      return new Cooling(Double.NaN, threeValues("cooling.targets", "50,48,47"), slowdown, maxForks, maxCores, say);
    final double[] margins = threeValues("cooling.margins", "5,3,2");
    final double idle = idleProperty.equals("measure") ? measureIdle(say) : Double.parseDouble(idleProperty);
    return new Cooling(idle, Arrays.stream(margins).map(m -> idle + m).toArray(), slowdown, maxForks, maxCores,
                       say);
  }

  /** The value of the property: 3 numbers separated by commas. */
  private static double[] threeValues(String property, String defaultValue) {
    final double[] values = Arrays.stream(System.getProperty(property, defaultValue).split(","))
        .mapToDouble(s -> Double.parseDouble(s.trim())).toArray();
    if (values.length != 3) throw new IllegalArgumentException(property + " must have 3 values");
    return values;
  }

  /**
   * E.g. "warm-up run; cool down to 50 °C before each benchmark; at most 4 forks in a row; if the CPU slows down ...,
   * up to 2 retries after cooling down to 48 and 47 °C (none with 3 or more busy cores)" (with "idle 45.6 °C; " at the start if the targets are
   * relative) -- for the description of the run.
   */
  String description() {
    return String.format("%swarm-up run; cool down to %s °C before each benchmark; at most %d forks in a row "
        + "(more in groups, cooling down before each); if the CPU slows down "
        + "(a fork's frequency > %s %% below the best), up to 2 retries after cooling down to %s and %s °C "
        + "(none with %s or more busy cores)",
        Double.isNaN(idle) ? "" : String.format("idle %.1f °C; ", idle),
        degrees(target(0)), maxForks, fmt(slowdownPercent), degrees(target(1)), degrees(target(2)), fmt(maxCores));
  }

  /** The temperature to cool down to before a benchmark (level 0), before its 2nd attempt (1) or its 3rd one (2). */
  double target(int level) {
    return targets[level];
  }

  /**
   * Waits until the CPU cools down to {@code target(level)}, at most {@link #MAX_WAIT_SECONDS}.
   * Prints what it waits for, if it has to wait. {@code reason} completes the message,
   * e.g. "before the next benchmark".
   */
  void coolDown(int level, String reason) throws InterruptedException {
    final double target = target(level);
    double temp = ThermalProfiler.temperature();
    if (temp <= target) return;
    say.accept(String.format("Waiting for the CPU to cool down to %s °C %s (now %.1f °C) ...", degrees(target), reason, temp));
    final long start = System.nanoTime();
    int below = 0;   // Consecutive readings at or below the target: one reading may be a random dip
    while (below < 2) {
      if (seconds(start) >= MAX_WAIT_SECONDS) {
        totalWaitSeconds += seconds(start);
        say.accept(String.format("  still %.1f °C after %d s, going on without waiting any longer",
            temp, MAX_WAIT_SECONDS));
        return;
      }
      Thread.sleep(POLL_MILLIS);
      temp = ThermalProfiler.temperature();
      below = temp <= target ? below + 1 : 0;
    }
    totalWaitSeconds += seconds(start);
    say.accept(String.format("  cooled down to %.1f °C in %d s", temp, Math.round(seconds(start))));
  }

  /** The total time spent waiting for the CPU to cool down, s. */
  double totalWaitSeconds() {
    return totalWaitSeconds;
  }

  /**
   * The indices of the forks during which the CPU slowed down: whose mean frequency is lower than {@code best}
   * by more than {@link #slowdownPercent}. {@code best} is the highest frequency of a fork seen so far
   * for this benchmark (in all its attempts).
   */
  List<Integer> slowForks(double[] forkFrequencies, double best) {
    final List<Integer> slow = new ArrayList<>();
    for (int i = 0; i < forkFrequencies.length; i++)
      if (forkFrequencies[i] < best * (1 - slowdownPercent / 100)) slow.add(i);
    return slow;
  }

  /**
   * Waits until the temperature of the idle CPU stops dropping (by less than {@value #IDLE_STABLE_DROP} °C
   * in {@value #IDLE_WINDOW_SECONDS} s, at most {@link #MAX_WAIT_SECONDS}) and returns it.
   */
  private static double measureIdle(Consumer<String> say) throws InterruptedException {
    say.accept("Measuring the idle temperature of the CPU ...");
    final List<Double> samples = new ArrayList<>();   // One per second
    final long start = System.nanoTime();
    while (true) {
      samples.add(ThermalProfiler.temperature());
      final int n = samples.size();
      if (n > IDLE_WINDOW_SECONDS && samples.get(n - 1 - IDLE_WINDOW_SECONDS) - samples.get(n - 1) < IDLE_STABLE_DROP
          || seconds(start) >= MAX_WAIT_SECONDS)
        break;
      Thread.sleep(1000);
    }
    final double[] last = samples.subList(samples.size() - 10, samples.size()).stream()
        .mapToDouble(Double::doubleValue).sorted().toArray();
    final double idle = (last[4] + last[5]) / 2;
    say.accept(String.format("  idle temperature %.1f °C", idle));
    return idle;
  }

  private static double seconds(long startNanos) {
    return (System.nanoTime() - startNanos) / 1e9;
  }

  /** E.g. "50" or "50.6" */
  private static String degrees(double t) {
    return fmt(Math.round(t * 10) / 10.0);
  }

  /** E.g. "3" or "2.5" */
  static String fmt(double x) {
    return x == Math.rint(x) ? String.valueOf((long) x) : String.valueOf(x);
  }

}

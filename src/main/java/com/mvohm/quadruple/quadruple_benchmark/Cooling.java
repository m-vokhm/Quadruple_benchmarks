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
 * <p>So the temperatures to wait for are set relative to the idle temperature of the CPU, measured at the start
 * of the run (it depends on the room and the background load): before each benchmark, the CPU cools down to
 * idle + {@code margins[0]}; if the CPU slowed down during the benchmark, it is run again after cooling down to
 * idle + {@code margins[1]}, then once more after idle + {@code margins[2]}; after the third attempt, the CPU cools
 * down to idle + {@code margins[2]} again. A wait is limited to {@link #MAX_WAIT_SECONDS}.
 *
 * <p>Settings (system properties):
 * <ul>
 * <li>{@code -Dcooling=off} -- no cooling and no retries;
 * <li>{@code -Dcooling.idle=<°C>} -- the idle temperature, instead of measuring it;
 * <li>{@code -Dcooling.margins=5,3,2} -- the margins above the idle temperature, °C;
 * <li>{@code -Dcooling.slowdown=3} -- the slowdown threshold, see {@link #slowForks}.
 * </ul>
 */
final class Cooling {

  static final int MAX_WAIT_SECONDS = 300;
  private static final int POLL_MILLIS = 500;

  /** Measuring the idle temperature: it is stable when it has dropped by less than this over the window. */
  private static final double IDLE_STABLE_DROP = 0.5;
  private static final int IDLE_WINDOW_SECONDS = 20;

  final double idle;
  final double[] margins;
  final double slowdownPercent;
  private final Consumer<String> say;
  private double totalWaitSeconds;

  private Cooling(double idle, double[] margins, double slowdownPercent, Consumer<String> say) {
    this.idle = idle;
    this.margins = margins;
    this.slowdownPercent = slowdownPercent;
    this.say = say;
  }

  /**
   * Cooling with the settings from the system properties, measuring the idle temperature if needed;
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
    final double[] margins = Arrays.stream(System.getProperty("cooling.margins", "5,3,2").split(","))
        .mapToDouble(s -> Double.parseDouble(s.trim())).toArray();
    if (margins.length != 3) throw new IllegalArgumentException("cooling.margins must have 3 values");
    final double slowdown = Double.parseDouble(System.getProperty("cooling.slowdown", "3"));
    final String idleProperty = System.getProperty("cooling.idle");
    final double idle = idleProperty != null ? Double.parseDouble(idleProperty) : measureIdle(say);
    return new Cooling(idle, margins, slowdown, say);
  }

  /** E.g. "idle 45.6 °C; cool down to 50.6 °C before each benchmark, ..." -- for the description of the run. */
  String description() {
    return String.format("idle %.1f °C; cool down to %.1f °C before each benchmark; if the CPU slows down "
        + "(a fork's frequency > %s %% below the best), up to 2 retries after cooling down to %.1f and %.1f °C",
        idle, target(0), fmt(slowdownPercent), target(1), target(2));
  }

  /** The temperature to cool down to: idle + {@code margins[level]}. */
  double target(int level) {
    return idle + margins[level];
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
    say.accept(String.format("Waiting for the CPU to cool down to %.1f °C %s (now %.1f °C) ...", target, reason, temp));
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

  private static String fmt(double x) {
    return x == Math.rint(x) ? String.valueOf((long) x) : String.valueOf(x);
  }

}

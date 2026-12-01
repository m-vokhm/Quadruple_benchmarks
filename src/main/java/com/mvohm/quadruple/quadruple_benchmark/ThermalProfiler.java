package com.mvohm.quadruple.quadruple_benchmark;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Collection;
import java.util.List;
import java.util.Set;
import java.util.stream.Stream;

import org.openjdk.jmh.infra.BenchmarkParams;
import org.openjdk.jmh.infra.IterationParams;
import org.openjdk.jmh.profile.InternalProfiler;
import org.openjdk.jmh.results.AggregationPolicy;
import org.openjdk.jmh.results.IterationResult;
import org.openjdk.jmh.results.Result;
import org.openjdk.jmh.results.ScalarResult;

/**
 * A JMH profiler showing the frequency and the temperature of the CPU during each iteration, to detect
 * the slowdown of the CPU when it heats up (Linux only: reads {@code /sys}).
 * Use: {@code -prof com.mvohm.quadruple.quadruple_benchmark.ThermalProfiler}.
 *
 * <p>During an iteration, a background thread reads the current frequencies of all the cores and the temperature
 * every {@value #SAMPLE_MILLIS} ms. Reports, per iteration:
 * <ul>
 * <li>{@code cpu.freq} -- the frequency of the fastest core, averaged over the iteration, MHz. A single-threaded
 *     benchmark keeps one core busy, which runs at the highest frequency, so this is (nearly) its frequency;
 * <li>{@code cpu.temp} -- the highest temperature of the CPU during the iteration, °C.
 * </ul>
 * A metric that cannot be read on this machine is not reported.
 */
public class ThermalProfiler implements InternalProfiler {

  static final int SAMPLE_MILLIS = 100;

  /** The names of the metrics. */
  static final String FREQUENCY = "cpu.freq", TEMPERATURE = "cpu.temp";

  /** The hwmon drivers of CPU temperature sensors: AMD, AMD (third-party), Intel. Their temp1 is the CPU's one. */
  private static final Set<String> CPU_SENSORS = Set.of("k10temp", "zenpower", "coretemp");

  private static final List<Path> FREQ_FILES = findFrequencyFiles();
  private static final Path TEMP_FILE = findTemperatureFile();

  private volatile boolean running;
  private Thread sampler;
  private double freqSum, maxTemp;
  private int freqSamples;

  @Override
  public String getDescription() {
    return "CPU frequency (of the fastest core) and temperature during the iterations";
  }

  @Override
  public void beforeIteration(BenchmarkParams benchmarkParams, IterationParams iterationParams) {
    freqSum = 0;
    freqSamples = 0;
    maxTemp = Double.NaN;
    running = true;
    sampler = new Thread(this::sample, "ThermalProfiler");
    sampler.setDaemon(true);
    sampler.start();
  }

  @Override
  public Collection<? extends Result> afterIteration(BenchmarkParams benchmarkParams,
                                                     IterationParams iterationParams, IterationResult result) {
    running = false;
    sampler.interrupt();
    try {
      sampler.join();
    } catch (final InterruptedException e) {
      Thread.currentThread().interrupt();
    }
    final List<Result> results = new ArrayList<>();
    if (freqSamples > 0)
      results.add(new ScalarResult(FREQUENCY, freqSum / freqSamples, "MHz", AggregationPolicy.AVG));
    if (!Double.isNaN(maxTemp))
      results.add(new ScalarResult(TEMPERATURE, maxTemp, "°C", AggregationPolicy.MAX));
    return results;
  }

  private void sample() {
    while (running) {
      final double freq = maxFrequencyMHz();
      final double temp = temperature();
      synchronized (this) {
        if (!Double.isNaN(freq)) {
          freqSum += freq;
          freqSamples++;
        }
        if (!Double.isNaN(temp) && !(temp <= maxTemp)) maxTemp = temp;
      }
      try {
        Thread.sleep(SAMPLE_MILLIS);
      } catch (final InterruptedException e) {
        return;
      }
    }
  }

  /** The current frequency of the fastest core, MHz, or NaN if unknown. */
  static double maxFrequencyMHz() {
    double max = Double.NaN;
    for (final Path file : FREQ_FILES) {
      final double kHz = readNumber(file);
      if (!Double.isNaN(kHz) && !(kHz <= max)) max = kHz;
    }
    return max / 1000;
  }

  /** The current temperature of the CPU, °C, or NaN if unknown. */
  static double temperature() {
    return TEMP_FILE == null ? Double.NaN : readNumber(TEMP_FILE) / 1000;
  }

  private static double readNumber(Path file) {
    try {
      return Double.parseDouble(Files.readString(file).trim());
    } catch (final IOException | RuntimeException e) {
      return Double.NaN;
    }
  }

  private static List<Path> findFrequencyFiles() {
    try (Stream<Path> cpus = Files.list(Path.of("/sys/devices/system/cpu"))) {
      return cpus.filter(p -> p.getFileName().toString().matches("cpu\\d+"))
          .map(p -> p.resolve("cpufreq/scaling_cur_freq")).filter(Files::isReadable).toList();
    } catch (final IOException | RuntimeException e) {
      return List.of();
    }
  }

  private static Path findTemperatureFile() {
    try (Stream<Path> hwmons = Files.list(Path.of("/sys/class/hwmon"))) {
      for (final Path hwmon : hwmons.toList()) {
        final Path name = hwmon.resolve("name"), temp = hwmon.resolve("temp1_input");
        if (Files.isReadable(name) && CPU_SENSORS.contains(Files.readString(name).trim()) && Files.isReadable(temp))
          return temp;
      }
    } catch (final IOException | RuntimeException e) {
      // No sensor
    }
    return null;
  }

}

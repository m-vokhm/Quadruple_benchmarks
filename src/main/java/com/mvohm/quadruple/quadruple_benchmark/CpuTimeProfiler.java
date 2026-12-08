package com.mvohm.quadruple.quadruple_benchmark;

import java.lang.management.GarbageCollectorMXBean;
import java.lang.management.ManagementFactory;
import java.util.Collection;
import java.util.List;

import org.openjdk.jmh.infra.BenchmarkParams;
import org.openjdk.jmh.infra.IterationParams;
import org.openjdk.jmh.profile.InternalProfiler;
import org.openjdk.jmh.results.AggregationPolicy;
import org.openjdk.jmh.results.IterationResult;
import org.openjdk.jmh.results.Result;
import org.openjdk.jmh.results.ScalarResult;

/**
 * A JMH profiler showing the CPU time spent by the whole JVM process (all threads, including the GC threads),
 * not only the time of the benchmark thread that JMH reports.
 * Use: {@code -prof com.mvohm.quadruple.quadruple_benchmark.CpuTimeProfiler}.
 *
 * <p>Reports, per iteration:
 * <ul>
 * <li>{@code cpu.time.norm} -- CPU time of the process per operation, ns/op;
 * <li>{@code cpu.cores} -- average number of busy CPU cores (CPU time / wall-clock time);
 * <li>{@code gc.pause.norm} -- time of GC pauses (as reported by the GC MXBeans) per operation, ns/op.
 * </ul>
 * For a single-threaded benchmark that allocates nothing, {@code cpu.time.norm} is close to the primary score
 * and {@code cpu.cores} is close to 1.
 */
public class CpuTimeProfiler implements InternalProfiler {

  /** The name of the metric of the busy cores: the CPU time of the process per wall-clock time. */
  static final String CORES = "cpu.cores";

  private final com.sun.management.OperatingSystemMXBean os =
      (com.sun.management.OperatingSystemMXBean) ManagementFactory.getOperatingSystemMXBean();
  private final List<GarbageCollectorMXBean> gcBeans = ManagementFactory.getGarbageCollectorMXBeans();

  private long startCpu, startWall, startGcMillis;

  @Override
  public String getDescription() {
    return "CPU time of the whole process (all threads, incl. GC) and GC pause time, per operation";
  }

  @Override
  public void beforeIteration(BenchmarkParams benchmarkParams, IterationParams iterationParams) {
    startGcMillis = gcMillis();
    startWall = System.nanoTime();
    startCpu = os.getProcessCpuTime();
  }

  @Override
  public Collection<? extends Result> afterIteration(BenchmarkParams benchmarkParams,
                                                     IterationParams iterationParams, IterationResult result) {
    final long cpu = os.getProcessCpuTime() - startCpu;
    final long wall = System.nanoTime() - startWall;
    final long gcNanos = (gcMillis() - startGcMillis) * 1_000_000L;
    final long ops = result.getMetadata().getAllOps();
    return List.of(
        new ScalarResult("cpu.time.norm", (double) cpu / ops, "ns/op", AggregationPolicy.AVG),
        new ScalarResult(CORES, (double) cpu / wall, "cores", AggregationPolicy.AVG),
        new ScalarResult("gc.pause.norm", (double) gcNanos / ops, "ns/op", AggregationPolicy.AVG));
  }

  private long gcMillis() {
    long sum = 0;
    for (final GarbageCollectorMXBean gc : gcBeans)
      sum += Math.max(0, gc.getCollectionTime());
    return sum;
  }

}

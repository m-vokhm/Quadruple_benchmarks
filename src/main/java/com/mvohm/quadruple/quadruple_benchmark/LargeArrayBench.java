package com.mvohm.quadruple.quadruple_benchmark;

import java.math.BigDecimal;
import java.math.MathContext;
import java.math.RoundingMode;
import java.util.concurrent.TimeUnit;

import org.openjdk.jmh.annotations.Benchmark;
import org.openjdk.jmh.annotations.BenchmarkMode;
import org.openjdk.jmh.annotations.Fork;
import org.openjdk.jmh.annotations.Level;
import org.openjdk.jmh.annotations.Measurement;
import org.openjdk.jmh.annotations.Mode;
import org.openjdk.jmh.annotations.OperationsPerInvocation;
import org.openjdk.jmh.annotations.OutputTimeUnit;
import org.openjdk.jmh.annotations.Scope;
import org.openjdk.jmh.annotations.Setup;
import org.openjdk.jmh.annotations.State;
import org.openjdk.jmh.annotations.Warmup;
import org.openjdk.jmh.infra.BenchmarkParams;

import com.mvohm.quadruple.Quadruple;
import com.mvohm.quadruple.quadruple_benchmark.BenchData.Operands;

/**
 * Arithmetic over large arrays, as in computations over matrices: {@code Quadruple} (instance and static forms)
 * versus {@code BigDecimal} with 38 digits.
 *
 * <p>Unlike {@link QuadArithmeticBench}, the results of the static forms and of {@code BigDecimal} are stored into
 * an array ({@code r[i] = a[i].add(b[i])}), as a real computation does, so they stay alive until overwritten
 * at the next pass. With millions of elements this loads the garbage collector heavily, while the instance form
 * of {@code Quadruple} ({@code r[i].assign(a[i]).add(b[i])}) allocates nothing.
 *
 * <p>The same benchmarks run on arrays of different sizes, each in its own nested class (JMH requires the number
 * of operations per invocation to be a compile-time constant): {@link Size4K} (the data fit in the CPU cache)
 * as a reference, {@link Size4M}, {@link Size8M}, {@link Size16M}. Each one has its own heap size
 * (2, 4, 8 and 16 GB). {@link Size8M_Heap6G}, {@link Size8M_Heap5G}, {@link Size8M_Heap4G} run the 8M arrays with smaller heaps,
 * to show the effect of a nearly full heap. To skip some of them, use the JMH exclude option,
 * e.g. {@code -e Size16M}.
 *
 * <p>To see the load the GC puts on the other CPU cores, run with
 * {@code -prof com.mvohm.quadruple.quadruple_benchmark.CpuTimeProfiler}.
 *
 * <p>Each invocation processes the whole array; the reported time is per one operation.
 * Data: the distribution of {@link BenchData.DataSet#NORMAL}, all values unique.
 */
public class LargeArrayBench {

  private static final MathContext MC_38 = new MathContext(38, RoundingMode.HALF_EVEN);

  private static final int K = 1024, M = 1024 * K;

  /**
   * The Quadruple data. A separate state from {@link BigDecimalData}, so that a benchmark creates only the data
   * it uses: gigabytes of unused BigDecimals in the heap would slow down the GC in the Quadruple benchmarks.
   * The size of the arrays is the number of operations per invocation, set by the nested class of the size.
   */
  @State(Scope.Thread)
  public static class QuadData {
    Quadruple[] a, b, r;

    @Setup(Level.Trial)
    public void setup(BenchmarkParams params) {
      final Operands operands = BenchData.largeNormalOperands(params.getOpsPerInvocation());
      a = operands.first();
      b = operands.second();
      r = BenchData.copies(a);
    }
  }

  /** The BigDecimal data: the same values as in {@link QuadData}, rounded to 38 digits. */
  @State(Scope.Thread)
  public static class BigDecimalData {
    BigDecimal[] a, b, r;

    @Setup(Level.Trial)
    public void setup(BenchmarkParams params) {
      final Operands operands = BenchData.largeNormalOperands(params.getOpsPerInvocation());
      a = BenchData.toBigDecimals38Parallel(operands.first());
      b = BenchData.toBigDecimals38Parallel(operands.second());
      r = new BigDecimal[a.length];
    }
  }

  @BenchmarkMode(Mode.AverageTime)
  @OutputTimeUnit(TimeUnit.NANOSECONDS)
  public abstract static class Base {

    // ---- Quadruple, instance forms: no allocation ----------------------------------------

    @Benchmark
    public void add_instance(QuadData d) {
      final Quadruple[] a = d.a, b = d.b, r = d.r;
      for (int i = 0; i < a.length; i++)
        r[i].assign(a[i]).add(b[i]);
    }

    @Benchmark
    public void subtract_instance(QuadData d) {
      final Quadruple[] a = d.a, b = d.b, r = d.r;
      for (int i = 0; i < a.length; i++)
        r[i].assign(a[i]).subtract(b[i]);
    }

    @Benchmark
    public void multiply_instance(QuadData d) {
      final Quadruple[] a = d.a, b = d.b, r = d.r;
      for (int i = 0; i < a.length; i++)
        r[i].assign(a[i]).multiply(b[i]);
    }

    @Benchmark
    public void divide_instance(QuadData d) {
      final Quadruple[] a = d.a, b = d.b, r = d.r;
      for (int i = 0; i < a.length; i++)
        r[i].assign(a[i]).divide(b[i]);
    }

    // ---- Quadruple, static forms: a new instance per operation, stored into the array ----

    @Benchmark
    public void add_static(QuadData d) {
      final Quadruple[] a = d.a, b = d.b, r = d.r;
      for (int i = 0; i < a.length; i++)
        r[i] = Quadruple.add(a[i], b[i]);
    }

    @Benchmark
    public void subtract_static(QuadData d) {
      final Quadruple[] a = d.a, b = d.b, r = d.r;
      for (int i = 0; i < a.length; i++)
        r[i] = Quadruple.subtract(a[i], b[i]);
    }

    @Benchmark
    public void multiply_static(QuadData d) {
      final Quadruple[] a = d.a, b = d.b, r = d.r;
      for (int i = 0; i < a.length; i++)
        r[i] = Quadruple.multiply(a[i], b[i]);
    }

    @Benchmark
    public void divide_static(QuadData d) {
      final Quadruple[] a = d.a, b = d.b, r = d.r;
      for (int i = 0; i < a.length; i++)
        r[i] = Quadruple.divide(a[i], b[i]);
    }

    // ---- BigDecimal, stored into the array ---------------------------------------------------

    @Benchmark
    public void add_BigDecimal(BigDecimalData d) {
      final BigDecimal[] a = d.a, b = d.b, r = d.r;
      for (int i = 0; i < a.length; i++)
        r[i] = a[i].add(b[i], MC_38);
    }

    @Benchmark
    public void subtract_BigDecimal(BigDecimalData d) {
      final BigDecimal[] a = d.a, b = d.b, r = d.r;
      for (int i = 0; i < a.length; i++)
        r[i] = a[i].subtract(b[i], MC_38);
    }

    @Benchmark
    public void multiply_BigDecimal(BigDecimalData d) {
      final BigDecimal[] a = d.a, b = d.b, r = d.r;
      for (int i = 0; i < a.length; i++)
        r[i] = a[i].multiply(b[i], MC_38);
    }

    @Benchmark
    public void divide_BigDecimal(BigDecimalData d) {
      final BigDecimal[] a = d.a, b = d.b, r = d.r;
      for (int i = 0; i < a.length; i++)
        r[i] = a[i].divide(b[i], MC_38);
    }
  }

  // ---- The sizes. A pass over a large array takes up to several seconds (BigDecimal, 16M), so an iteration ----
  // ---- is at least one full pass, whatever its time limit.                                               ----
  // ---- The heap is about 3 times the live data of BigDecimal (~115 bytes per number, 3 arrays): with less, ----
  // ---- G1 runs short of space (evacuation failures, full GC pauses of over a second at 16M with 10 GB).    ----

  @OperationsPerInvocation(4 * K)
  @Fork(value = 3, jvmArgsAppend = {"-Xms2g", "-Xmx2g"})
  @Warmup(iterations = 5, time = 1)
  @Measurement(iterations = 5, time = 1)
  public static class Size4K extends Base {}

  @OperationsPerInvocation(4 * M)
  @Fork(value = 3, jvmArgsAppend = {"-Xms4g", "-Xmx4g"})
  @Warmup(iterations = 3, time = 1)
  @Measurement(iterations = 5, time = 1)
  public static class Size4M extends Base {}

  @OperationsPerInvocation(8 * M)
  @Fork(value = 3, jvmArgsAppend = {"-Xms8g", "-Xmx8g"})
  @Warmup(iterations = 3, time = 1)
  @Measurement(iterations = 5, time = 1)
  public static class Size8M extends Base {}

  // ---- The same 8M arrays with smaller heaps, to show how the cost of GC grows as the heap fills up.
  // ---- The live data of BigDecimal take ~3.3 GB (measured by full GCs): ~40 % of the 8 GB heap, ~55 % of 6 GB,
  // ---- ~65 % of 5 GB, ~80 % of 4 GB. With 4 GB, G1 runs short of space: evacuation failures and a full GC
  // ---- of ~0.4 s at every pass over the arrays.
  // ---- To exclude only them, use {@code -e Size8M_}; {@code -e Size8M} excludes all four.

  @OperationsPerInvocation(8 * M)
  @Fork(value = 3, jvmArgsAppend = {"-Xms6g", "-Xmx6g"})
  @Warmup(iterations = 3, time = 1)
  @Measurement(iterations = 5, time = 1)
  public static class Size8M_Heap6G extends Base {}

  @OperationsPerInvocation(8 * M)
  @Fork(value = 3, jvmArgsAppend = {"-Xms5g", "-Xmx5g"})
  @Warmup(iterations = 3, time = 1)
  @Measurement(iterations = 5, time = 1)
  public static class Size8M_Heap5G extends Base {}

  @OperationsPerInvocation(8 * M)
  @Fork(value = 3, jvmArgsAppend = {"-Xms4g", "-Xmx4g"})
  @Warmup(iterations = 3, time = 1)
  @Measurement(iterations = 5, time = 1)
  public static class Size8M_Heap4G extends Base {}

  /** Requires a machine with 32 GB of RAM or more; on smaller ones exclude it with {@code -e Size16M}. */
  @OperationsPerInvocation(16 * M)
  @Fork(value = 3, jvmArgsAppend = {"-Xms16g", "-Xmx16g"})
  @Warmup(iterations = 3, time = 1)
  @Measurement(iterations = 5, time = 1)
  public static class Size16M extends Base {}

}

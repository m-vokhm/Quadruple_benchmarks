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
import org.openjdk.jmh.infra.Blackhole;

import com.mvohm.quadruple.quadruple_benchmark.BenchData.DataSet;

/**
 * {@link BigDecimal} counterparts of the conversions measured in {@link ConversionBench}, for comparison:
 * <ul>
 * <li>{@code valueOf_long} -- {@code BigDecimal.valueOf(long)}, vs {@code assign(long)}, on the same values;
 * <li>{@code new_double} -- {@code new BigDecimal(double, MC_38)}, vs {@code assign(double)}, on the same values,
 *     rounded to 38 digits as all the {@code BigDecimal} arithmetic here;
 * <li>{@code doubleValue}, {@code toString} -- on the {@link DataSet#NORMAL} values rounded to 38 digits,
 *     so that the strings are about as long as those of {@code Quadruple.toString()}.
 * </ul>
 *
 * <p>{@code BigDecimal} caches its string after the first {@code toString()} call, so {@code toString} works on
 * fresh copies of the values, made before each invocation. Such per-invocation setup is acceptable here,
 * as an invocation processes the whole array of {@link #SIZE} values, not a single one.
 */
@State(Scope.Thread)
@BenchmarkMode(Mode.AverageTime)
@OutputTimeUnit(TimeUnit.NANOSECONDS)
@Fork(value = 3, jvmArgsAppend = {"-Xms2g", "-Xmx2g"})
@Warmup(iterations = 5, time = 1)
@Measurement(iterations = 5, time = 1)
public class BigDecimalConversionBench {

  static final int SIZE = QuadArithmeticBench.SIZE;

  private static final MathContext MC_38 = new MathContext(38, RoundingMode.HALF_EVEN);

  private long[]        longs;
  private double[]      normalDoubles;
  private BigDecimal[]  values;         // NORMAL values rounded to 38 digits
  private double[]      doubleResults;

  @Setup(Level.Trial)
  public void setup() {
    longs         = BenchData.randomLongs(SIZE);
    normalDoubles = BenchData.randomNormalDoubles(SIZE);
    values        = BenchData.toBigDecimals(BenchData.operands(DataSet.NORMAL, SIZE).first());
    for (int i = 0; i < SIZE; i++)
      values[i] = values[i].round(MC_38);
    doubleResults = new double[SIZE];
  }

  /**
   * Copies of the values without the cached string, made anew before each invocation; a separate state,
   * so that only {@code toString} pays for making them (outside of the measured time anyway).
   */
  @State(Scope.Thread)
  public static class FreshValues {
    BigDecimal[] values;

    @Setup(Level.Invocation)
    public void setup(BigDecimalConversionBench bench) {
      if (values == null)
        values = new BigDecimal[SIZE];
      for (int i = 0; i < SIZE; i++)    // New instances share the digits, but have no cached string
        values[i] = new BigDecimal(bench.values[i].unscaledValue(), bench.values[i].scale());
    }
  }

  // ---- To BigDecimal ------------------------------------------------------------------

  @Benchmark @OperationsPerInvocation(SIZE)
  public void valueOf_long(Blackhole bh) {
    for (int i = 0; i < SIZE; i++)
      bh.consume(BigDecimal.valueOf(longs[i]));
  }

  @Benchmark @OperationsPerInvocation(SIZE)
  public void new_double(Blackhole bh) {
    for (int i = 0; i < SIZE; i++)
      bh.consume(new BigDecimal(normalDoubles[i], MC_38));
  }

  // ---- From BigDecimal ----------------------------------------------------------------

  @Benchmark @OperationsPerInvocation(SIZE)
  public void doubleValue() {
    for (int i = 0; i < SIZE; i++)
      doubleResults[i] = values[i].doubleValue();
  }

  @Benchmark @OperationsPerInvocation(SIZE)
  public void toString(FreshValues fresh, Blackhole bh) {
    final BigDecimal[] values = fresh.values;
    for (int i = 0; i < SIZE; i++)
      bh.consume(values[i].toString());
  }

}

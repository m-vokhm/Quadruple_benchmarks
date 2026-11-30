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
import org.openjdk.jmh.annotations.Param;
import org.openjdk.jmh.annotations.Scope;
import org.openjdk.jmh.annotations.Setup;
import org.openjdk.jmh.annotations.State;
import org.openjdk.jmh.annotations.Warmup;
import org.openjdk.jmh.infra.Blackhole;

import com.mvohm.quadruple.quadruple_benchmark.ParseData.StringSet;

/**
 * Parsing of the same strings as in {@link ParseBench} by {@code new BigDecimal(String, MC_38)}, for comparison.
 * The {@code SPECIAL} set is not applicable ({@code BigDecimal} does not accept {@code NaN}, {@code Infinity}).
 */
@State(Scope.Thread)
@BenchmarkMode(Mode.AverageTime)
@OutputTimeUnit(TimeUnit.NANOSECONDS)
@Fork(value = 3, jvmArgsAppend = {"-Xms2g", "-Xmx2g"})
@Warmup(iterations = 5, time = 1)
@Measurement(iterations = 5, time = 1)
public class BigDecimalParseBench {

  static final int SIZE = QuadArithmeticBench.SIZE;

  private static final MathContext MC_38 = new MathContext(38, RoundingMode.HALF_EVEN);

  @Param({"SHORT", "FULL", "LONG", "BIG_EXP", "SUBNORMAL", "INTEGER", "DIGITS_20", "DIGITS_80"})
  private StringSet stringSet;

  private String[] strings;

  @Setup(Level.Trial)
  public void setup() {
    strings = ParseData.strings(stringSet, SIZE);
  }

  @Benchmark @OperationsPerInvocation(SIZE)
  public void new_String(Blackhole bh) {
    for (int i = 0; i < SIZE; i++)
      bh.consume(new BigDecimal(strings[i], MC_38));
  }

}

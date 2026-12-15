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
import com.mvohm.quadruple.quadruple_benchmark.BenchData.Operands;

/**
 * {@link BigDecimal} arithmetic with the precision of 38 decimal digits, for comparison with {@link QuadShuffledBench}:
 * the same values, rounded to 38 digits, combined in the same way.
 */
@State(Scope.Thread)
@BenchmarkMode(Mode.AverageTime)
@OutputTimeUnit(TimeUnit.NANOSECONDS)
@Fork(value = 3, jvmArgsAppend = {"-Xms2g", "-Xmx2g"})
@Warmup(iterations = 5, time = 1)
@Measurement(iterations = 5, time = 1)
public class BigDecimalShuffledBench {

  static final int SIZE = QuadShuffledBench.SIZE;
  private static final int MASK = QuadShuffledBench.MASK;

  /** Precision comparable with that of Quadruple (128 bits ~ 38.5 decimal digits) */
  private static final MathContext MC_38 = new MathContext(38, RoundingMode.HALF_EVEN);

  private BigDecimal[] op1, op2, sqrtArgs;
  private int shift = 0, stride = 1;

  @Setup(Level.Trial)
  public void setup() {
    final Operands operands = BenchData.operands(DataSet.NORMAL, SIZE);
    op1 = BenchData.toBigDecimals38(operands.first());
    op2 = BenchData.toBigDecimals38(operands.second());
    sqrtArgs = BenchData.toBigDecimals38(BenchData.absValues(operands.first()));
  }

  private int nextShift()  { return shift = shift + QuadShuffledBench.SHIFT_STEP & MASK; }

  private int nextStride() { return stride = stride + QuadShuffledBench.STRIDE_STEP & MASK; }

  @Benchmark @OperationsPerInvocation(SIZE)
  public void add(Blackhole bh) {
    final int shift = nextShift();
    for (int i = 0; i < SIZE; i++)
      bh.consume(op1[i].add(op2[i + shift & MASK], MC_38));
  }

  @Benchmark @OperationsPerInvocation(SIZE)
  public void subtract(Blackhole bh) {
    final int shift = nextShift();
    for (int i = 0; i < SIZE; i++)
      bh.consume(op1[i].subtract(op2[i + shift & MASK], MC_38));
  }

  @Benchmark @OperationsPerInvocation(SIZE)
  public void multiply(Blackhole bh) {
    final int shift = nextShift();
    for (int i = 0; i < SIZE; i++)
      bh.consume(op1[i].multiply(op2[i + shift & MASK], MC_38));
  }

  @Benchmark @OperationsPerInvocation(SIZE)
  public void divide(Blackhole bh) {
    final int shift = nextShift();
    for (int i = 0; i < SIZE; i++)
      bh.consume(op1[i].divide(op2[i + shift & MASK], MC_38));
  }

  @Benchmark @OperationsPerInvocation(SIZE)
  public void sqrt(Blackhole bh) {
    final int stride = nextStride();
    for (int i = 0; i < SIZE; i++)
      bh.consume(sqrtArgs[i * stride & MASK].sqrt(MC_38));
  }

}

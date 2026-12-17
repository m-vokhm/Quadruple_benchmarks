package com.mvohm.quadruple.quadruple_benchmark;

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

import com.mvohm.quadruple.QuadValue;
import com.mvohm.quadruple.Quadruple;
import com.mvohm.quadruple.quadruple_benchmark.BenchData.DataSet;
import com.mvohm.quadruple.quadruple_benchmark.BenchData.Operands;

/**
 * Arithmetic of the immutable {@link QuadValue} (Quadruple 1.4.0 and later), on the same values, combined
 * the same way, as in {@link QuadShuffledBench}. Each operation creates a new instance,
 * so the results are to be compared with those of the static forms there.
 * <p>
 * This class is not compiled for the previous versions of Quadruple, see the {@code before-1.4} profile in pom.xml,
 * so no other class may refer to it.
 */
@State(Scope.Thread)
@BenchmarkMode(Mode.AverageTime)
@OutputTimeUnit(TimeUnit.NANOSECONDS)
@Fork(value = 3, jvmArgsAppend = {"-Xms2g", "-Xmx2g"})
@Warmup(iterations = 5, time = 1)
@Measurement(iterations = 5, time = 1)
public class QuadValueShuffledBench {

  private static final int SIZE = QuadShuffledBench.SIZE;
  private static final int MASK = QuadShuffledBench.MASK;

  private QuadValue[] op1, op2;
  private QuadValue[] sqrtArgs;     // Absolute values of op1
  private int shift = 0, stride = 1;

  @Setup(Level.Trial)
  public void setup() {
    final Operands operands = BenchData.operands(DataSet.NORMAL, SIZE);
    op1 = toValues(operands.first());
    op2 = toValues(operands.second());
    sqrtArgs = toValues(BenchData.absValues(operands.first()));
  }

  private static QuadValue[] toValues(Quadruple[] source) {
    final QuadValue[] result = new QuadValue[source.length];
    for (int i = 0; i < source.length; i++)
      result[i] = new QuadValue(source[i]);
    return result;
  }

  private int nextShift()  { return shift = shift + QuadShuffledBench.SHIFT_STEP & MASK; }

  private int nextStride() { return stride = stride + QuadShuffledBench.STRIDE_STEP & MASK; }

  @Benchmark @OperationsPerInvocation(SIZE)
  public void add(Blackhole bh) {
    final int shift = nextShift();
    for (int i = 0; i < SIZE; i++)
      bh.consume(op1[i].add(op2[i + shift & MASK]));
  }

  @Benchmark @OperationsPerInvocation(SIZE)
  public void subtract(Blackhole bh) {
    final int shift = nextShift();
    for (int i = 0; i < SIZE; i++)
      bh.consume(op1[i].subtract(op2[i + shift & MASK]));
  }

  @Benchmark @OperationsPerInvocation(SIZE)
  public void multiply(Blackhole bh) {
    final int shift = nextShift();
    for (int i = 0; i < SIZE; i++)
      bh.consume(op1[i].multiply(op2[i + shift & MASK]));
  }

  @Benchmark @OperationsPerInvocation(SIZE)
  public void divide(Blackhole bh) {
    final int shift = nextShift();
    for (int i = 0; i < SIZE; i++)
      bh.consume(op1[i].divide(op2[i + shift & MASK]));
  }

  @Benchmark @OperationsPerInvocation(SIZE)
  public void sqrt(Blackhole bh) {
    final int stride = nextStride();
    for (int i = 0; i < SIZE; i++)
      bh.consume(sqrtArgs[i * stride & MASK].sqrt());
  }

}

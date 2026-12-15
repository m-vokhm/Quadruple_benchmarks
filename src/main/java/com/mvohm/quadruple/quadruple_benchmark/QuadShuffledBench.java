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

import com.mvohm.quadruple.Quadruple;
import com.mvohm.quadruple.quadruple_benchmark.BenchData.DataSet;
import com.mvohm.quadruple.quadruple_benchmark.BenchData.Operands;

/**
 * The same arithmetic on the same values as in {@link QuadArithmeticBench} with the {@link DataSet#NORMAL} data set,
 * but the operands are combined differently in each invocation, so that the branch predictor of the CPU
 * can't memorize them.
 *
 * <p>{@code QuadArithmeticBench} processes the same {@link #SIZE} pairs of operands over and over,
 * and a modern CPU learns which way each conditional jump goes for each of them, though the data are random.
 * In real calculations the data are mostly new, the jumps that depend on them are often mispredicted,
 * and each misprediction costs about as much as dozens of simple operations.
 *
 * <p>Here the second operands are shifted relative to the first ones by a different distance in each invocation,
 * which gives {@code SIZE * SIZE}, i.e. about 16 million, different pairs, still within the CPU cache.
 * The arguments of the square root are taken in a different order in each invocation.
 */
@State(Scope.Thread)
@BenchmarkMode(Mode.AverageTime)
@OutputTimeUnit(TimeUnit.NANOSECONDS)
@Fork(value = 3, jvmArgsAppend = {"-Xms2g", "-Xmx2g"})
@Warmup(iterations = 5, time = 1)
@Measurement(iterations = 5, time = 1)
public class QuadShuffledBench {

  static final int SIZE = QuadArithmeticBench.SIZE;
  /** {@code SIZE} is a power of 2, {@code i & MASK} is {@code i} modulo {@code SIZE} */
  static final int MASK = SIZE - 1;
  /** The change of the shift between invocations. It's odd, so the shift takes all the values from 0 to {@code SIZE - 1} */
  static final int SHIFT_STEP = 1237;
  /** The change of the stride between invocations. It's even, so the stride is always odd,
   * and {@code i * stride & MASK} takes all the values from 0 to {@code SIZE - 1} */
  static final int STRIDE_STEP = 2 * SHIFT_STEP;

  private Quadruple[] op1, op2;     // The operands, never change
  private Quadruple[] sqrtArgs;     // Absolute values of op1
  private Quadruple[] results;      // Targets for the instance forms
  private int shift = 0, stride = 1;

  @Setup(Level.Trial)
  public void setup() {
    final Operands operands = BenchData.operands(DataSet.NORMAL, SIZE);
    op1 = operands.first();
    op2 = operands.second();
    sqrtArgs = BenchData.absValues(op1);
    results = BenchData.copies(op1);
  }

  private int nextShift()  { return shift = shift + SHIFT_STEP & MASK; }

  private int nextStride() { return stride = stride + STRIDE_STEP & MASK; }

  // ---- Instance forms -----------------------------------------------------------------

  @Benchmark @OperationsPerInvocation(SIZE)
  public void add_instance() {
    final int shift = nextShift();
    for (int i = 0; i < SIZE; i++)
      results[i].assign(op1[i]).add(op2[i + shift & MASK]);
  }

  @Benchmark @OperationsPerInvocation(SIZE)
  public void subtract_instance() {
    final int shift = nextShift();
    for (int i = 0; i < SIZE; i++)
      results[i].assign(op1[i]).subtract(op2[i + shift & MASK]);
  }

  @Benchmark @OperationsPerInvocation(SIZE)
  public void multiply_instance() {
    final int shift = nextShift();
    for (int i = 0; i < SIZE; i++)
      results[i].assign(op1[i]).multiply(op2[i + shift & MASK]);
  }

  @Benchmark @OperationsPerInvocation(SIZE)
  public void divide_instance() {
    final int shift = nextShift();
    for (int i = 0; i < SIZE; i++)
      results[i].assign(op1[i]).divide(op2[i + shift & MASK]);
  }

  @Benchmark @OperationsPerInvocation(SIZE)
  public void sqrt_instance() {
    final int stride = nextStride();
    for (int i = 0; i < SIZE; i++)
      results[i].assign(sqrtArgs[i * stride & MASK]).sqrt();
  }

  // ---- Static forms -------------------------------------------------------------------

  @Benchmark @OperationsPerInvocation(SIZE)
  public void add_static(Blackhole bh) {
    final int shift = nextShift();
    for (int i = 0; i < SIZE; i++)
      bh.consume(Quadruple.add(op1[i], op2[i + shift & MASK]));
  }

  @Benchmark @OperationsPerInvocation(SIZE)
  public void subtract_static(Blackhole bh) {
    final int shift = nextShift();
    for (int i = 0; i < SIZE; i++)
      bh.consume(Quadruple.subtract(op1[i], op2[i + shift & MASK]));
  }

  @Benchmark @OperationsPerInvocation(SIZE)
  public void multiply_static(Blackhole bh) {
    final int shift = nextShift();
    for (int i = 0; i < SIZE; i++)
      bh.consume(Quadruple.multiply(op1[i], op2[i + shift & MASK]));
  }

  @Benchmark @OperationsPerInvocation(SIZE)
  public void divide_static(Blackhole bh) {
    final int shift = nextShift();
    for (int i = 0; i < SIZE; i++)
      bh.consume(Quadruple.divide(op1[i], op2[i + shift & MASK]));
  }

  @Benchmark @OperationsPerInvocation(SIZE)
  public void sqrt_static(Blackhole bh) {
    final int stride = nextStride();
    for (int i = 0; i < SIZE; i++)
      bh.consume(Quadruple.sqrt(sqrtArgs[i * stride & MASK]));
  }

}

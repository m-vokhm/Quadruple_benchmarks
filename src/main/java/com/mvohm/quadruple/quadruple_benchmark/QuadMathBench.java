package com.mvohm.quadruple.quadruple_benchmark;

import java.util.Random;
import java.util.concurrent.TimeUnit;
import java.util.function.DoubleSupplier;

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

import com.mvohm.quadruple.QuadMath;
import com.mvohm.quadruple.Quadruple;

/**
 * The most used functions of {@link QuadMath} (Quadruple 1.6.0 and later), the versions for {@link Quadruple}
 * (those for {@code QuadValue} use the same code). The functions take hundreds of nanoseconds,
 * so rough estimates are enough: 2 forks of 3 iterations, the scores are precise to a few percent.
 *
 * <p>The arguments are random, with all the 128 bits of the mantissa, in the ranges typical for each function
 * (e.g. {@code -20 < x < 20} for {@code exp} and {@code sin}, {@code e^-20 < x < e^20} for {@code log});
 * as in {@link QuadShuffledBench}, they are taken in a different order in each invocation,
 * and the pairs (triples) of arguments of {@code pow}, {@code hypot} and {@code fma} are combined differently.
 *
 * <p>This class is not compiled for the previous versions of Quadruple, see the {@code before-1.4}
 * and {@code before-1.6} profiles in pom.xml, so no other class may refer to it.
 */
@State(Scope.Thread)
@BenchmarkMode(Mode.AverageTime)
@OutputTimeUnit(TimeUnit.NANOSECONDS)
@Fork(value = 2, jvmArgsAppend = {"-Xms2g", "-Xmx2g"})
@Warmup(iterations = 3, time = 1)
@Measurement(iterations = 3, time = 1)
public class QuadMathBench {

  /** Fewer values than in the arithmetic: an invocation still takes a few milliseconds */
  private static final int SIZE = 1024;
  private static final int MASK = SIZE - 1;

  /** Within {@code (-20, 20)}: arguments of exp, sin, cos, tan, atan, and the exponents of pow */
  private Quadruple[] moderate;
  /** Within {@code (e^-20, e^20)}: arguments of log and the bases of pow */
  private Quadruple[] positive;
  /** Within {@code (-1, 1)}: arguments of asin, the addends of fma */
  private Quadruple[] unit;
  /** 2, 3 or 4: integer exponents of pow */
  private long[] smallIntegers;

  private int shift = 0, stride = 1;

  @Setup(Level.Trial)
  public void setup() {
    final Random random = new Random(20261222);
    moderate = values(() -> random.nextDouble() * 40 - 20, random);
    positive = values(() -> Math.exp(random.nextDouble() * 40 - 20), random);
    unit = values(() -> random.nextDouble() * 2 - 1, random);
    smallIntegers = new long[SIZE];
    for (int i = 0; i < SIZE; i++)
      smallIntegers[i] = 2 + random.nextInt(3);
  }

  /** {@code SIZE} values of {@code source}, with random lower bits of the mantissa beyond the 53 bits of a double */
  private static Quadruple[] values(DoubleSupplier source, Random random) {
    final Quadruple[] result = new Quadruple[SIZE];
    for (int i = 0; i < SIZE; i++) {
      final double value = source.getAsDouble();
      final double tail = Math.ulp(value) * (random.nextDouble() - 0.5);
      result[i] = new Quadruple(value).add(new Quadruple(tail));
    }
    return result;
  }

  private int nextShift()  { return shift = shift + QuadShuffledBench.SHIFT_STEP & MASK; }

  private int nextStride() { return stride = stride + QuadShuffledBench.STRIDE_STEP & MASK; }

  /** {@code fma(a, b, c)}: the product of values of different magnitudes, plus a value within (-1, 1) */
  @Benchmark @OperationsPerInvocation(SIZE)
  public void fma(Blackhole bh) {
    final int shift = nextShift(), stride = nextStride();
    for (int i = 0; i < SIZE; i++)
      bh.consume(QuadMath.fma(positive[i], moderate[i + shift & MASK], unit[i * stride & MASK]));
  }

  /** {@code hypot(x, y)}: the exponents of x and y differ by up to about 30 */
  @Benchmark @OperationsPerInvocation(SIZE)
  public void hypot(Blackhole bh) {
    final int shift = nextShift();
    for (int i = 0; i < SIZE; i++)
      bh.consume(QuadMath.hypot(positive[i], moderate[i + shift & MASK]));
  }

  @Benchmark @OperationsPerInvocation(SIZE)
  public void cbrt(Blackhole bh) {
    final int stride = nextStride();
    for (int i = 0; i < SIZE; i++)
      bh.consume(QuadMath.cbrt(moderate[i * stride & MASK]));
  }

  @Benchmark @OperationsPerInvocation(SIZE)
  public void exp(Blackhole bh) {
    final int stride = nextStride();
    for (int i = 0; i < SIZE; i++)
      bh.consume(QuadMath.exp(moderate[i * stride & MASK]));
  }

  @Benchmark @OperationsPerInvocation(SIZE)
  public void log(Blackhole bh) {
    final int stride = nextStride();
    for (int i = 0; i < SIZE; i++)
      bh.consume(QuadMath.log(positive[i * stride & MASK]));
  }

  @Benchmark @OperationsPerInvocation(SIZE)
  public void pow(Blackhole bh) {
    final int shift = nextShift();
    for (int i = 0; i < SIZE; i++)
      bh.consume(QuadMath.pow(positive[i], moderate[i + shift & MASK]));
  }

  /**
   * {@code pow(x, n)} for {@code n} from 2 to 4: computed exactly by multiplication, then rounded
   * (for {@code n = 5}, the exact power of a 113-bit mantissa would take more than 512 bits, and {@code pow} would use
   * {@code exp(n log x)} instead)
   */
  @Benchmark @OperationsPerInvocation(SIZE)
  public void powSmallInteger(Blackhole bh) {
    final int shift = nextShift();
    for (int i = 0; i < SIZE; i++)
      bh.consume(QuadMath.pow(moderate[i], smallIntegers[i + shift & MASK]));
  }

  @Benchmark @OperationsPerInvocation(SIZE)
  public void sin(Blackhole bh) {
    final int stride = nextStride();
    for (int i = 0; i < SIZE; i++)
      bh.consume(QuadMath.sin(moderate[i * stride & MASK]));
  }

  @Benchmark @OperationsPerInvocation(SIZE)
  public void cos(Blackhole bh) {
    final int stride = nextStride();
    for (int i = 0; i < SIZE; i++)
      bh.consume(QuadMath.cos(moderate[i * stride & MASK]));
  }

  @Benchmark @OperationsPerInvocation(SIZE)
  public void tan(Blackhole bh) {
    final int stride = nextStride();
    for (int i = 0; i < SIZE; i++)
      bh.consume(QuadMath.tan(moderate[i * stride & MASK]));
  }

  @Benchmark @OperationsPerInvocation(SIZE)
  public void atan(Blackhole bh) {
    final int stride = nextStride();
    for (int i = 0; i < SIZE; i++)
      bh.consume(QuadMath.atan(moderate[i * stride & MASK]));
  }

  @Benchmark @OperationsPerInvocation(SIZE)
  public void asin(Blackhole bh) {
    final int stride = nextStride();
    for (int i = 0; i < SIZE; i++)
      bh.consume(QuadMath.asin(unit[i * stride & MASK]));
  }

}

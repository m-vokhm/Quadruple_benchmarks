# Quadruple benchmarks

[JMH](https://github.com/openjdk/jmh) benchmarks for [Quadruple](https://github.com/m-vokhm/Quadruple),
a Java floating-point type with a 128-bit mantissa and a 32-bit exponent.

They serve two purposes:
- to compare the performance of different versions of `Quadruple` (e.g. to make sure that refactoring
  does not slow it down, or to measure the effect of an optimization);
- to compare `Quadruple` with `BigDecimal` of comparable precision (38 decimal digits).

## What is measured

| Class | What |
|---|---|
| `QuadArithmeticBench` | `add`, `subtract`, `multiply`, `divide`, `sqrt` of `Quadruple`, in the instance form (`r.assign(a).add(b)`, the result goes to a preallocated instance) and in the static form (`Quadruple.add(a, b)`, creates a new instance); `assign(Quadruple)` alone as a baseline for the instance form |
| `BigDecimalArithmeticBench` | the same operations of `BigDecimal` with `MathContext(38, HALF_EVEN)`, on the same values |
| `ConversionBench` | `assign(long)`, `assign(double)` (normal and subnormal), `assign(BigDecimal)` (exact ~100-digit and short up to 19-digit values), `doubleValue()`, `bigDecimalValue()`, `toString()` |
| `ParseBench` | `assign(String)` on different kinds of strings |

Constructors are not measured separately: they create an empty instance and call the corresponding `assign()`.
Arithmetic with `long` and `double` arguments is not measured either: it is the same `Quadruple` arithmetic
plus a negligible conversion.

### Data

All the data are pseudo-random with a fixed seed and do not depend on the `Quadruple` version under test
(the operands are built from their binary parts, the strings from random digits), so all runs process exactly
the same values. Each benchmark invocation processes an array of 4096 values (or pairs of operands),
the reported time is per one operation.

The speed of `Quadruple` depends on the code branch the operands lead to, so the arithmetic runs on several data sets
(parameter `dataSet`):

| Data set | Operands |
|---|---|
| `NORMAL` | random 128-bit mantissas, close binary exponents (-64..64) |
| `WIDE_EXP` | exponents differ by more than 129 bits: in addition, the smaller operand vanishes |
| `SUBNORMAL` | both operands subnormal (multiplication underflows to zero) |
| `SUBNORMAL_MIXED` | a subnormal and a value near 1 (multiplication and division give subnormal results) |

`BigDecimal` runs on `NORMAL` and `WIDE_EXP` only. Parsing runs on the string sets (parameter `stringSet`):
`SHORT` (`123.45`, `6.02e23`), `FULL` (40 digits, as produced by `toString()`), `LONG` (60..100 digits),
`BIG_EXP` (exponents up to the limits of the range), `SUBNORMAL`, `INTEGER`, `SPECIAL` (`NaN`, `-Infinity`, `MAX_VALUE`, `0.0`...).

## Building

Requires Java 17+ and Maven. The version of `Quadruple` is set by the `quadruple.version` property (default 1.2.1);
it is taken from the local Maven repository, so a version not published to Maven Central
must first be installed there with `mvn install` in the Quadruple project.

    mvn clean package                              # -> target/benchmarks-1.2.1.jar
    mvn clean package -Dquadruple.version=1.2.2-SNAPSHOT   # -> target/benchmarks-1.2.2-SNAPSHOT.jar

The name of the jar includes the version of `Quadruple`, so jars for different versions can coexist.

## Running

    java -jar target/benchmarks-1.2.1.jar                          # everything, ~35 minutes
    java -jar target/benchmarks-1.2.1.jar ParseBench               # one class (a regular expression)
    java -jar target/benchmarks-1.2.1.jar 'QuadArithmeticBench.add' -p dataSet=NORMAL
    java -jar target/benchmarks-1.2.1.jar -l                       # list the benchmarks
    java -jar target/benchmarks-1.2.1.jar -h                       # all JMH options

By default each benchmark runs in 3 forks (separate JVMs), each with 5 one-second warmup iterations
(discarded) and 5 one-second measurement iterations. For a quick check (not for reliable numbers):

    java -jar target/benchmarks-1.2.1.jar -f 1 -wi 2 -w 1s -i 2 -r 1s

To save the results for later comparison:

    java -jar target/benchmarks-1.2.1.jar -rf json -rff results/2026_11_28/1.2.1_full_1454.json

### Memory allocation

The instance forms of `Quadruple` arithmetic must not allocate heap memory. To check it, add the GC profiler:

    java -jar target/benchmarks-1.2.1.jar QuadArithmeticBench -prof gc

and look at `gc.alloc.rate.norm` (bytes per operation): it must be 0 for the instance forms
and 40 (one `Quadruple` instance) for the static ones.

## Comparing versions

1. Build jars for both versions (see above) and run them on the same machine, under the same conditions
   (idle machine, same power profile), saving the results with `-rf json`.
2. Compare:

       java -cp target/benchmarks-1.2.1.jar com.mvohm.quadruple.quadruple_benchmark.CompareResults \
            results/2026_11_28/1.2.1_full_1454.json results/<date>/1.2.2-SNAPSHOT_full_<time>.json

`CompareResults` compares the **medians over forks**. Occasionally the JIT compiles the same code differently in one
of the forks, which makes that fork several percent (rarely, several times) slower; the median is not affected
by a single such fork, unlike the mean reported by JMH. Marks in the output:

- `SLOWER` / `faster`: the difference exceeds 2% and the ranges over forks of the two versions do not overlap;
- `?`: the difference exceeds 2% but the ranges overlap; recheck this benchmark with more forks (`-f 10`)
  on both versions;
- `ALLOC a -> b B/op`: the allocation per operation changed (if both runs used `-prof gc`).

## Results

The [`results`](results) directory contains the saved results: `<version>_<date>.json` (JMH output)
and `<version>_<date>.env.txt` (machine, OS, JDK, power profile).

Baseline, Quadruple 1.2.1, AMD Ryzen 7 170, OpenJDK 21.0.13, `NORMAL` data set,
ns per operation (medians over forks):

| Operation | Quadruple, instance | Quadruple, static | BigDecimal (38 digits) |
|---|---:|---:|---:|
| add | 6.95 | 7.65 | 394 |
| subtract | 6.91 | 7.87 | 410 |
| multiply | 63.8 | 64.4 | 502 |
| divide | 98.6 | 100 | 424 |
| sqrt | 501 | 500 | 3809 |

Note that these numbers are not comparable with the older ones in the Quadruple README,
which were obtained with a previous version of these benchmarks that had considerable measurement overhead.

## License

[Apache License 2.0](LICENSE.md)

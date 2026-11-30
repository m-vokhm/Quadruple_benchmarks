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
| `BigDecimalConversionBench` | the `BigDecimal` counterparts: `BigDecimal.valueOf(long)`, `new BigDecimal(double, MathContext(38))`, `doubleValue()`, `toString()` (on values rounded to 38 digits) |
| `ParseBench` | `assign(String)` on different kinds of strings |
| `BigDecimalParseBench` | `new BigDecimal(String, MathContext(38))` on the same strings |
| `LargeArrayBench` | arithmetic over large arrays (4K to 16M elements), as in computations over matrices: Quadruple versus `BigDecimal` under the load on the garbage collector (see below) |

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
`SHORT` (`123.45`, `6.02e23`), `DIGITS_20`, `FULL` (40 digits, as produced by `toString()`), `DIGITS_80`
(mantissas of 20, 40 and 80 digits, exponents -40..40), `LONG` (60..100 digits),
`BIG_EXP` (exponents up to the limits of the range), `SUBNORMAL`, `INTEGER`,
`SPECIAL` (`NaN`, `-Infinity`, `MAX_VALUE`, `0.0`...; not for `BigDecimal`).

### Large arrays

`LargeArrayBench` stores the results into an array, as a real computation does (`r[i] = a[i].add(b[i])`
for `BigDecimal` and the static forms of `Quadruple`, `r[i].assign(a[i]).add(b[i])` for the instance form),
so with millions of elements the static forms and especially `BigDecimal` load the garbage collector heavily.
The GC does much of its work on other CPU cores, which the wall-clock time does not show; to see it, run with
`CpuTimeProfiler` (see below), which reports the CPU time of the whole JVM per operation (`cpu.time.norm`),
the number of busy cores (`cpu.cores`) and the time of GC pauses (`gc.pause.norm`).

Each size is a nested class with its own heap: `Size4K` (2 GB; the data fit in the CPU cache), `Size4M` (4 GB),
`Size8M` (8 GB), `Size16M` (16 GB, **needs a machine with 32 GB of RAM or more**). `Size8M_Heap6G`,
`Size8M_Heap5G`, `Size8M_Heap4G` run the 8M arrays with smaller heaps, to show how the cost of GC grows
as the heap fills up (with 4 GB, about 80% of it is taken by live data).

## Building

Requires Java 17+ and Maven. The version of `Quadruple` is set by the `quadruple.version` property (default 1.2.1);
it is taken from the local Maven repository, so a version not published to Maven Central
must first be installed there with `mvn install` in the Quadruple project.

    mvn clean package                              # -> target/benchmarks-1.2.1.jar
    mvn clean package -Dquadruple.version=1.2.2-SNAPSHOT   # -> target/benchmarks-1.2.2-SNAPSHOT.jar

The name of the jar includes the version of `Quadruple`, so jars for different versions can coexist.

## Running

The simplest way is the script `run.sh`, which runs JMH and saves everything about the run
(see [Results](#results)):

    ./run.sh [-Q <Quadruple version>] [JMH options] [benchmarks]

`-Q` selects the version of `Quadruple` (by default the one in `pom.xml`); the jar for it is built if it does not exist.
Everything else is passed to JMH. The same can be done from an IDE by running the class `RunBenchmarks`
as a Java application with the JMH options as the program arguments, or from the command line:

    java -cp target/benchmarks-1.2.1.jar com.mvohm.quadruple.quadruple_benchmark.RunBenchmarks [JMH options] [benchmarks]

The JMH runner can also be used directly, `java -jar target/benchmarks-1.2.1.jar [JMH options] [benchmarks]`;
then nothing is saved unless `-rf json -rff <file>` is given.

### Choosing the benchmarks

| Option | Meaning | Example |
|---|---|---|
| *(none)* | all the benchmarks: about 2 hours; on a machine with less than 32 GB of RAM add `-e Size16M` | `./run.sh -e Size16M` |
| `<regexp>` | only the benchmarks whose full names (`package.Class.method`) contain a match of the regular expression; several can be given | `./run.sh ParseBench BigDecimalParseBench` |
| `-e <regexp>` | exclude the matching benchmarks | `./run.sh LargeArrayBench -e Size16M -e Size8M_` |
| `-p <param>=<values>` | run only with the given values of a parameter (comma-separated) | `./run.sh QuadArithmeticBench -p dataSet=NORMAL,WIDE_EXP` |
| `-l` | list the benchmarks (with a regexp: the matching ones) and exit | `java -jar target/benchmarks-1.2.1.jar -l Parse` |
| `-lp` | the same with their parameters | |
| `-h` | all the options of JMH | |

Mind that a regexp matches a part of the name: `ParseBench` also selects `BigDecimalParseBench`
(use `'\.ParseBench'` to select only the former), `Size8M` selects all the `Size8M*` classes (`'Size8M\.'` selects
only the one with the default heap). Quote regexps with special characters for the shell: `'QuadArithmeticBench.add_.*'`.

### How long and how precisely

By default (set in the benchmark classes) each benchmark runs in 3 forks, i.e. 3 separate JVMs
(differences between JVM runs, e.g. in JIT compilation, are often larger than between iterations);
each fork makes 5 warmup iterations of 1 second (to let the JIT compile the code; their results are discarded)
and 5 measurement iterations of 1 second (3 warmup iterations for the large arrays). The options override these:

| Option | Meaning |
|---|---|
| `-f <n>` | number of forks; `-f 10` to recheck a suspicious benchmark, `-f 1` for a quick try |
| `-wi <n>` | number of warmup iterations |
| `-w <time>` | duration of a warmup iteration, e.g. `1s`, `500ms` |
| `-i <n>` | number of measurement iterations |
| `-r <time>` | duration of a measurement iteration |

A quick check that everything works (the numbers are rough):

    ./run.sh -f 1 -wi 2 -w 1s -i 2 -r 1s QuadArithmeticBench

### Profilers

| Option | Adds to the results |
|---|---|
| `-prof gc` | `gc.alloc.rate.norm`: bytes allocated on the heap per operation; also the number and time of GCs |
| `-prof com.mvohm.quadruple.quadruple_benchmark.CpuTimeProfiler` | `cpu.time.norm`: CPU time of all the threads of the JVM (including the GC) per operation, ns; `cpu.cores`: average number of busy cores; `gc.pause.norm`: time of GC pauses per operation, ns. Meant for `LargeArrayBench` |

The instance forms of `Quadruple` arithmetic must not allocate heap memory: with `-prof gc`, their
`gc.alloc.rate.norm` must be 0 (40 for the static forms: one `Quadruple` instance).

The complete run for the large arrays:

    ./run.sh LargeArrayBench -e Size16M -prof gc -prof com.mvohm.quadruple.quadruple_benchmark.CpuTimeProfiler

### Other useful options

| Option | Meaning |
|---|---|
| `-jvmArgsAppend '<args>'` | additional JVM options for the forks, e.g. `-jvmArgsAppend '-XX:+UseParallelGC'` |
| `-foe true` | stop at the first failed benchmark (by default, JMH reports the failure and goes on) |

### Conditions

For reliable numbers the machine should be idle (no browser, IDE, builds), on AC power, with the same power
profile for the runs to be compared; the description of the machine, the power profile and the power supply
are recorded in the log of each run.

## Comparing versions

1. Run the benchmarks with both versions on the same machine, under the same conditions
   (idle machine, same power profile), e.g. `./run.sh` and `./run.sh -Q 1.2.2-SNAPSHOT`.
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

Each run made by `run.sh` (or `RunBenchmarks`) is saved into `results/<YYYY_MM_DD>/`, under the name
`<Quadruple version>_<full or the benchmarks>_<HHMM>`:

| File | Contents |
|---|---|
| `.log` | the description of the machine (CPU, power profile, memory, OS, JDK, commit of the benchmarks, command line), then the console output of JMH (its environment header lines are kept only where they change) |
| `.json` | the results of JMH, for `CompareResults` and `ResultTables` |
| `.summary.md` | compact tables: Quadruple versus `BigDecimal` (`NORMAL` data set), allocation, large arrays |
| `.details.md` | every iteration of every fork, statistics over the forks |
| `.summary.tsv`, `.details.tsv` | the same tables, tab-separated, to be pasted into a spreadsheet |

In the tables, a value is the **median over forks**; `±` is the half-range of the fork means, (max - min) / 2;
a fork differing from the median by more than 5% is an outlier: it is excluded from `±`, the value is marked
with `*` and the fork is listed under the table. `BD/Q` is how many times `Quadruple` is faster than `BigDecimal`.
For the large arrays, *clock* is the wall-clock time and *total CPU* is the CPU time of all the threads
(clock × the number of busy cores).

The tables can be (re)made from any JSON file of JMH:

    java -cp target/benchmarks-1.2.1.jar com.mvohm.quadruple.quadruple_benchmark.ResultTables <result.json>

The older runs (before `run.sh`) have a `.env.txt` with the description of the machine instead of the log.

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

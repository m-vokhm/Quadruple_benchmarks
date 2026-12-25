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
| `BigDecimalArithmeticBench` | the same operations of `BigDecimal` with `MathContext(38, HALF_EVEN)`, on the same values rounded to 38 digits |
| `QuadShuffledBench`, `BigDecimalShuffledBench` | the same arithmetic on the `NORMAL` data set, with the operands combined differently in each invocation (see [Repeated and shuffled operands](#repeated-and-shuffled-operands)) |
| `QuadValueShuffledBench` | the same operations of the immutable `QuadValue` (Quadruple 1.4.0 and later) on the same shuffled operands; each of them creates a new instance, like the static form of `Quadruple` |
| `QuadMathBench` | the most used functions of `QuadMath` (Quadruple 1.6.0 and later): `fma`, `hypot`, `cbrt`, `exp`, `log`, `pow` (with real and with small integer exponents), `sin`, `cos`, `tan`, `atan`, `asin`; rough estimates, 2 forks of 3 iterations |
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
the same values. Each benchmark invocation processes an array of 4096 values (or pairs of operands; 1024 in `QuadMathBench`),
the reported time is per one operation.

The speed of `Quadruple` depends on the code branch the operands lead to, so the arithmetic runs on several data sets
(parameter `dataSet`):

| Data set | Operands |
|---|---|
| `NORMAL` | random 128-bit mantissas, close binary exponents (-64..64) |
| `WIDE_EXP` | exponents differ by more than 129 bits: in addition, the smaller operand vanishes |
| `SUBNORMAL` | both operands subnormal (multiplication underflows to zero) |
| `SUBNORMAL_MIXED` | a subnormal and a value near 1 (multiplication and division give subnormal results) |

`BigDecimal` runs on `NORMAL` and `WIDE_EXP` only, on the same values rounded to 38 digits (before 2026-12-08
they were exact, 78-100 digits long, which made `BigDecimal` arithmetic 2-2.4 times slower). Parsing runs on the string sets (parameter `stringSet`):
`SHORT` (`123.45`, `6.02e23`), `DIGITS_20`, `FULL` (40 digits, as produced by `toString()`), `DIGITS_80`
(mantissas of 20, 40 and 80 digits, exponents -40..40), `LONG` (60..100 digits),
`BIG_EXP` (exponents up to the limits of the range), `SUBNORMAL`, `INTEGER`,
`SPECIAL` (`NaN`, `-Infinity`, `MAX_VALUE`, `0.0`...; not for `BigDecimal`).

### Repeated and shuffled operands

`QuadArithmeticBench` and `BigDecimalArithmeticBench` process the same 4096 pairs of operands over and over.
The data are random, but the branch predictor of a modern CPU memorizes which way each conditional jump goes for each pair,
so the jumps cost nothing. In real calculations, e.g. over matrices, the data are mostly new, and each mispredicted jump
costs as much as dozens of simple operations. `QuadShuffledBench` and `BigDecimalShuffledBench` use the same values,
but shift the second operands relative to the first ones by a different distance in each invocation, which gives about
16 million different pairs that still fit in the CPU cache; the arguments of `sqrt` are taken in a different order.

With Quadruple 1.3.0, the difference is large, while the arithmetic of 1.3.1 has almost no unpredictable branches, so the difference is small
(instance methods, ns per operation):

| Operation | 1.3.0, repeated | 1.3.0, shuffled | 1.3.1, repeated | 1.3.1, shuffled |
|---|---:|---:|---:|---:|
| add | 6.61 | 17.8 | 9.41 | 12.4 |
| subtract | 6.45 | 17.5 | 9.77 | 12.7 |
| multiply | 12.3 | 17.6 | 16.3 | 16.5 |
| divide | 27.0 | 45.9 | 25.2 | 25.3 |
| sqrt | 30.1 | 46.9 | 14.9 | 17.1 |

There is one more effect that these benchmarks do *not* show, since JMH runs each of them in a separate JVM.
In 1.3.0 the speed of `multiply` depended on what the program had done before: after any use of `divide`, `sqrt`,
`toString` or parsing it took about 29 ns on shuffled operands instead of 18.5. These operations share a method computing a carry,
and the statistics of its branches, collected by the JVM over all of them, made the JIT compiler replace conditional moves with
jumps. In 1.3.1 `multiply` does not use that method, and its speed does not depend on the other operations.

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

Requires Java 17+ and Maven. The version of `Quadruple` is set by the `quadruple.version` property (default 1.7.1).
The versions from 1.7.1 on are taken from Maven Central (`io.github.m-vokhm:quadruple`); the earlier ones exist only
under the old coordinates `com.mvohm.quadruple:Quadruple` and must first be installed to the local Maven repository,
with `mvn install` in the Quadruple project or from the jars of its [releases](https://github.com/m-vokhm/Quadruple/releases)
(`mvn install:install-file -Dfile=Quadruple-1.3.1.jar`). For them, the old coordinates are set by two more properties
(`run.sh` and `run.cmd` do it by themselves):

    mvn clean package                              # -> target/benchmarks-1.7.1.jar
    mvn clean package -Dquadruple.version=1.3.1 -Dquadruple.groupId=com.mvohm.quadruple \
                      -Dquadruple.artifactId=Quadruple -P before-1.4   # -> target/benchmarks-1.3.1.jar

The versions before 1.4.0 don't have the class `QuadValue`, so the profile `before-1.4` excludes its benchmark
(and that of `QuadMath`); the versions before 1.6.0 don't have all the functions of `QuadMath` measured here,
so the profile `before-1.6` excludes `QuadMathBench` (`run.sh` and `run.cmd` activate the right profile by themselves). The name of the jar includes the version of `Quadruple`, so jars for different versions can coexist.

## Running

The simplest way is the script `run.sh`, which runs JMH and saves everything about the run
(see [Results](#results)):

    ./run.sh [-Q <Quadruple version>] [JMH options] [benchmarks]

On Windows, the same is done by `run.cmd`, with the same arguments (`run.cmd -Q 1.3.1 QuadArithmeticBench`),
but without the cooling of the CPU described below, which needs the sensors of Linux.

`-Q` selects the version of `Quadruple` (by default the one in `pom.xml`); the jar for it is built if it does not exist.
Everything else is passed to JMH. On Linux, the script also lets the CPU cool down to the same temperature before
each benchmark, runs more than 4 forks in groups, and reruns a benchmark during which the CPU slowed down
(see [CPU heating and cooling](#cpu-heating-and-cooling)).
The same can be done from an IDE by running the class `RunBenchmarks` as a Java application with the JMH options
as the program arguments, or from the command line:

    java -cp target/benchmarks-1.3.1.jar com.mvohm.quadruple.quadruple_benchmark.RunBenchmarks [JMH options] [benchmarks]

The JMH runner can also be used directly, `java -jar target/benchmarks-1.3.1.jar [JMH options] [benchmarks]`;
then nothing is saved unless `-rf json -rff <file>` is given, and there is no cooling.

### Choosing the benchmarks

| Option | Meaning | Example |
|---|---|---|
| *(none)* | all the benchmarks: several hours (with the cooling); on a machine with less than 32 GB of RAM add `-e Size16M` | `./run.sh -e Size16M` |
| `<regexp>` | only the benchmarks whose full names (`package.Class.method`) contain a match of the regular expression; several can be given | `./run.sh ParseBench BigDecimalParseBench` |
| `-e <regexp>` | exclude the matching benchmarks | `./run.sh LargeArrayBench -e Size16M -e Size8M_` |
| `-p <param>=<values>` | run only with the given values of a parameter (comma-separated) | `./run.sh QuadArithmeticBench -p dataSet=NORMAL,WIDE_EXP` |
| `-l` | list the benchmarks (with a regexp: the matching ones) and exit | `java -jar target/benchmarks-1.3.1.jar -l Parse` |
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
| `-f <n>` | number of forks; `-f 10` to recheck a suspicious benchmark (run in groups of at most 4, see [CPU heating and cooling](#cpu-heating-and-cooling)), `-f 1` for a quick try |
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
| `-prof com.mvohm.quadruple.quadruple_benchmark.ThermalProfiler` | `cpu.freq`: frequency of the fastest core (for a single-threaded benchmark, the frequency it ran at), averaged over the iteration, MHz; `cpu.temp`: highest CPU temperature during the iteration, °C. Linux only. **Affects the results**: with it, `multiply` on subnormal numbers runs ~19% slower (probably its thread changes the JIT compilation of the benchmark). For diagnostics only; `run.sh` reads the same sensors itself, outside the JVM of the benchmark |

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

### CPU heating and cooling

A CPU under load heats up and, at its temperature limit, lowers its frequency, so the same code runs slower.
On a laptop this happens within seconds: on the AMD Ryzen 7 170 used for the results below, one busy core takes the CPU
from 59 to its limit of 92 °C in under 10 seconds; after that, the frequency depends on how hot the heatsink is,
and it drifts from 4.6 to 4.2 GHz in a minute and a half of load. In a long run, the heatsink warms up and the later
benchmarks run slower: a full run without cooling was on average about 3.5% slower than an earlier one
(though with profilers, i.e. not quite under the same conditions), which is comparable to the drop of the frequency
and more than the 2% threshold of `CompareResults`. A benchmark started after the CPU had cooled down to 48 °C
ran about 1% faster than one started at 60 °C (the idle temperature being 46 °C).

The temperature under load says little (it is always at the limit); what matters is how cool the CPU, and its
heatsink, are when a benchmark starts, and the frequency it ran at. So `RunBenchmarks` (and `run.sh`) does
the following, on Linux, if the temperature of the CPU can be read:

1. Each benchmark, with each combination of its parameters, runs in a JMH process of its own.
   Before it, the CPU cools down to **50 °C** (from about 90 °C it takes 20-40 seconds).
   The target is the same for every run: it used to be set relative to the idle temperature measured at the start
   of each run, but that varied from 43.6 to 49.8 °C (with the room and with how hot the laptop was after the previous
   runs), and so did the conditions of the runs to compare.
2. Before the first benchmark, a **warm-up run** of it is made, with the same options (at most 4 forks), and its
   results are discarded (`>>> Warm-up run, discarded` in the log). Without it, the first benchmark of a run started
   with a cold heatsink and was faster than the others: cooling down to 50 °C takes the CPU back to the target,
   but not the heatsink and the heat pipes, which stay warmer after a benchmark than at the start of a run.
3. At most **4 forks run in a row**. In a run of 10 forks (about 100 s) the CPU got hotter from fork to fork, and the
   last forks were 1.5-2% slower than the first ones (most of this drift is within the first minute); with 3-4 forks
   it stays within 1%. More forks (`-f`) run in groups, each by a JMH process of its own, as equal as possible
   (10: 4 + 3 + 3), with the CPU cooling down to the same target before each group (`>>> Forks 5-7 of 10` in the log).
   The results of the groups are merged into one result, as if JMH had run all the forks at once: the raw data
   are concatenated, and the score, its error and percentiles are computed from them the way JMH computes them.
4. At the end of each measurement iteration (when JMH prints `Iteration n: ...`), `RunBenchmarks` reads the frequency
   of the fastest core and the temperature, and adds them to the results as `cpu.freq` and `cpu.temp`.
   It reads them from its own process, so nothing is added to the JVM of the benchmark: a profiler doing this inside
   that JVM (`ThermalProfiler`) turned out to affect the results.
5. If during some fork the frequency (the median over its iterations) was more than 3% lower than in the fastest
   fork of this benchmark, the benchmark (all its forks, in all the groups) is run again after the CPU cools down
   to 48 °C, and if needed once more after 47 °C. Of the attempts, the one whose slowest fork was the fastest goes
   into the results. After the third attempt, the CPU cools down to 47 °C again.
   There is no retry for a benchmark that kept **3 or more cores busy** (`cpu.cores` of `CpuTimeProfiler`,
   the median over the forks; without this profiler, the check is always made): with 3.5-4 busy cores
   (`BigDecimal` in `LargeArrayBench` on 8M elements, where the garbage collector works hard), the frequency of all
   the cores drops by load, not by heat, and varies from fork to fork by up to 7%, but the times of the forks do not
   follow it, so the retries only took time (up to 2 hours for `LargeArrayBench`). Such a slowdown is reported in the
   log with `not run again: 3.8 cores busy`.
6. A wait is limited to 5 minutes; if the CPU does not cool down by then (e.g. the room got warmer), the run goes on,
   with a message. In a hot room, set lower targets (`cooling.targets`).

The waits (`Waiting for the CPU to cool down to ...`) and the retries (`CPU slowdown: fork 2 at 4447 MHz, ...`)
are shown on the console and recorded in the log, with the total waiting time and the list of rerun benchmarks
at the end. The cooling adds about half a minute per benchmark (and per group of forks), i.e. roughly doubles the
time of the run. The settings of the cooling are in the header of the log (`Cooling:`).

The settings are Java system properties; with `run.sh` they are given in `JAVA_OPTS`
(in an IDE, as VM arguments of `RunBenchmarks`):

| Property | Meaning |
|---|---|
| `-Dcooling=off` | no cooling, no warm-up run, no groups of forks and no retries: all the benchmarks in one JMH process, as JMH runs them |
| `-Dcooling.targets=50,48,47` | the temperatures to cool down to before a benchmark (and each group of its forks), before its 2nd attempt and before its 3rd one, °C |
| `-Dcooling.maxForks=4` | the most forks run in a row |
| `-Dcooling.slowdown=3` | the slowdown of a fork, in % of the frequency of the fastest fork, that causes a retry |
| `-Dcooling.maxCores=3` | no retry if the benchmark kept this many cores busy or more (with `CpuTimeProfiler`) |
| `-Dcooling.idle=measure` or `-Dcooling.idle=<°C>` | instead of `cooling.targets`, targets relative to the idle temperature, measured at the start of the run (waiting until the temperature stops dropping) or given |
| `-Dcooling.margins=5,3,2` | with `cooling.idle`: how much above the idle temperature the targets are, °C |

    JAVA_OPTS="-Dcooling=off" ./run.sh -f 1 -wi 2 -i 2 QuadArithmeticBench

## Comparing versions

1. Run the benchmarks with both versions on the same machine, under the same conditions
   (idle machine, same power profile, the same cooling settings) and with the same options, preferably one right
   after the other. Both versions should be built by the same compiler: the Eclipse compiler and `javac` produce
   different bytecode, which can run at a different speed. The results of the releases
   in `results/` were obtained with the versions built by `javac`, i.e. by `mvn install` in the Quadruple project,
   with these options:

       ./run.sh -Q 1.3.1 -e Size16M -prof gc -prof com.mvohm.quadruple.quadruple_benchmark.CpuTimeProfiler

   so the version to compare runs with the same options, after `-Q 1.4.0-SNAPSHOT` (which must come first).

   **Keeping the options the same is up to you**: `CompareResults` does not check it. Different profilers, numbers of
   forks or iterations, or cooling settings can shift the results by more than the 2% threshold. The options
   and the cooling settings of a run are in the header of its log (`Run:`, `Cooling:`).

   To check a change in one operation, a short run of its benchmarks is usually enough, with the same options:

       ./run.sh -Q 1.4.0-SNAPSHOT -e Size16M -prof gc \
            -prof com.mvohm.quadruple.quadruple_benchmark.CpuTimeProfiler QuadArithmeticBench.multiply

   `CompareResults` compares the benchmarks present in both files and lists the rest as present in only one of them.
2. Compare:

       java -cp target/benchmarks-1.3.1.jar com.mvohm.quadruple.quadruple_benchmark.CompareResults \
            results/1.3.1/1.3.1_full.json runs/<date>/1.4.0-SNAPSHOT_full_<time>.json

`CompareResults` compares the **medians over forks**. Occasionally the JIT compiles the same code differently in one
of the forks, which makes that fork several percent (rarely, several times) slower; the median is not affected
by a single such fork, unlike the mean reported by JMH. Marks in the output:

- `SLOWER` / `faster`: the difference exceeds 2% and the ranges over forks of the two versions do not overlap;
- `?`: the difference exceeds 2% but the ranges overlap; recheck this benchmark with more forks (`-f 10`)
  on both versions;
- `ALLOC a -> b B/op`: the allocation per operation changed (if both runs used `-prof gc`).

## Results

Each run made by `run.sh` (or `RunBenchmarks`) is saved into `runs/<YYYY_MM_DD>/` (not in git), under the name
`<Quadruple version>_<full or the benchmarks>_<HHMM>`.

The directory `results/` contains the full results for each release of Quadruple, starting from 1.2.1,
in `results/<version>/<version>_full.*` (for 1.4.0, only `1.4.0_shuffled.*`, since the code of `Quadruple` that the other
benchmarks measure is the same as in 1.3.1; for 1.6.1, only `1.6.1_math.*`, the functions of `QuadMath`; 1.7.0 has a full run again, on Java 21, where the jar of Quadruple is a multi-release one, and a run of `QuadMathBench` with `fma`, `hypot` and `cbrt`; for 1.7.1, only `1.7.1_math.*`). Some of them are assembled from several runs, where a benchmark was
taken from a run of another version if the code it measures is the same in both; `SOURCES.md` in each directory
tells which run each benchmark is from. All the results there were obtained with the same benchmarks
on the same machine and can be compared with each other, except for the times of `BigDecimal`: before 1.3.0
they are overstated by up to 37% (see [SOURCES.md](results/1.3.0/SOURCES.md) of 1.3.0).

| File | Contents |
|---|---|
| `.log` | the description of the machine (CPU, power profile, memory, OS, JDK, commit of the benchmarks, command line, cooling settings), then the console output of JMH (its environment header lines are kept only where they change), with the waits for cooling and the retries |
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

    java -cp target/benchmarks-1.3.1.jar com.mvohm.quadruple.quadruple_benchmark.ResultTables <result.json>

The assembled results have a `.env.txt` with the description of the machine instead of a log of the same name.

Quadruple 1.4.0 (`results/1.4.0`), AMD Ryzen 7 170, OpenJDK 21.0.13,
`NORMAL` data set, shuffled operands, ns per operation (medians over forks):

| Operation | Quadruple, instance | Quadruple, static | QuadValue | BigDecimal (38 digits) |
|---|---:|---:|---:|---:|
| add | 12.4 | 12.2 | 12.9 | 180 |
| subtract | 12.5 | 12.3 | 13.1 | 182 |
| multiply | 16.4 | 15.7 | 16.2 | 179 |
| divide | 25.2 | 25.5 | 26.5 | 180 |
| sqrt | 16.9 | 16.8 | 19.8 | 2216 |

The functions of `QuadMath`, Quadruple 1.6.1 (`results/1.6.1`), ns per operation, precise to about 3%:

| Function | Arguments | Time |
|---|---|---:|
| `exp(x)` | -20 < x < 20 | 299 |
| `log(x)` | e^-20 < x < e^20 | 413 |
| `pow(x, y)` | e^-20 < x < e^20, -20 < y < 20 | 1570 |
| `pow(x, n)` | -20 < x < 20, n = 2, 3, 4 | 119 |
| `sin(x)`, `cos(x)` | -20 < x < 20 | 599, 555 |
| `tan(x)` | -20 < x < 20 | 814 |
| `atan(x)` | -20 < x < 20 | 571 |
| `asin(x)` | -1 < x < 1 | 938 |

## License

[Apache License 2.0](LICENSE.md)

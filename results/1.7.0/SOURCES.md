# Quadruple 1.7.0

One full run of 2026-12-22, 14:53, of the release 1.7.0 (the jar from `~/.m2`, byte for byte the published one),
on Java 21, so that the classes of `META-INF/versions/21` (with `Math.unsignedMultiplyHigh()`) are used:
the jar of the benchmarks keeps `Multi-Release: true` in its manifest, and the JVM loads them from it.
The same options as for the other full runs: `./run.sh -Q 1.7.0 -e Size16M -prof gc -prof com.mvohm.quadruple.quadruple_benchmark.CpuTimeProfiler`.

**The machine was a little slower on that day than on the days of the runs of 1.3.1 and 1.4.0**: the code that has not changed
since then (addition, subtraction, square root, conversions, parsing, `BigDecimal`) is 3-6% slower here than in their results,
and the mean frequency of the CPU over the forks was 4570 MHz, against 4610 MHz in the run of 1.3.1. When 1.4.0 and 1.7.0
were run in turn on the next morning (2 forks each, twice), addition and square root took the same time in both
(12.6 / 12.6 ns and 18.3 / 18.2 ns), and multiplication 17.7 / 16.3 ns. So the gain of 1.7.0 (multiplication, division,
`toString()` and the functions of `QuadMath`, which use the products of 64-bit words) is to be judged by such runs in turn
(see also [CHANGES.md](https://github.com/m-vokhm/Quadruple/blob/master/CHANGES.md) of Quadruple), not by comparing
this run with those of other days; within this run, all the values are consistent with each other.

The functions of `QuadMath` (`QuadMathBench`) in this run are 9-21% faster than in the [results of 1.6.1](../1.6.1),
where they were run without cooling.

`1.7.0_math.*` is a separate run of `QuadMathBench` of 2026-12-23, 12:03, without cooling, made for comparison with 1.7.1:
it includes `fma`, `hypot` and `cbrt`, which were added to `QuadMathBench` only then. The other functions agree
with the full run within 1-3%.

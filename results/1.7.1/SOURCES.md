# Quadruple 1.7.1

One run of 2026-12-23, 12:06, of the release 1.7.1 (the jar from `~/.m2`, byte for byte the published one), on Java 21:
only the functions of `QuadMath` (`QuadMathBench`), without cooling (`JAVA_OPTS="-Dcooling=off"`), 2 forks of 3 iterations.
Right before it, at 12:03, the same benchmarks were run for 1.7.0 ([`../1.7.0/1.7.0_math.*`](../1.7.0)), since `fma`, `hypot`
and `cbrt` were added to `QuadMathBench` only now. 1.7.1 changes only these three functions:

| Function | 1.7.0 | 1.7.1 |
|---|---|---|
| `fma` | 72.7 ns | 47.0 ns |
| `hypot` | 171 ns | 127 ns |
| `cbrt` | 417 ns | 287 ns |

The other functions are the same in both runs within 0-2% (`atan` within 4.4%), and the run of 1.7.0 agrees
with its full run of the day before ([`1.7.0_full.*`](../1.7.0)) within 1-3%.

There is no full run: the code that the other benchmarks measure is the same as in 1.7.0 (use the [results of 1.7.0](../1.7.0)).

# Quadruple 1.6.1

One run of 2026-12-22, 09:43, of the release 1.6.1 (the jar from `~/.m2`, byte for byte the published one):
only the functions of `QuadMath` (`QuadMathBench`), without cooling (`JAVA_OPTS="-Dcooling=off"`), 2 forks of 3 iterations.
The values are precise to about 3%: the iterations within a fork differ by 1-3%, the forks by up to 6%
(`pow` 1615 / 1525 ns, `sin` 583 / 615 ns).

There is no full run: 1.5.0, 1.6.0 and 1.6.1 add `QuadMath` and don't change the code that the other benchmarks measure
(for them, use the [results of 1.3.1](../1.3.1) and [1.4.0](../1.4.0)).

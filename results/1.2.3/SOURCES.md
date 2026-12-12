# Quadruple 1.2.3

There was no full run of this version. The results are assembled from three runs made with the same version
of the benchmarks (commit `d199c16`), on the same machine and JVM. Each benchmark is taken from a run
in which the code it measures was the same as in tag `v1.2.3` (checked by comparing the bytecode):

| Benchmarks | Number | Run |
|---|---:|---|
| `ParseBench`, `BigDecimalParseBench`, `toString()` of `Quadruple` and `BigDecimal` | 19 | `1.2.3-SNAPSHOT`, 2026-12-09, 17:06, identical to `v1.2.3`; the log is in this directory |
| the rest of `ConversionBench` | 7 | `1.2.4-SNAPSHOT`, 2026-12-10, 19:05: the conversions were not changed yet; the log is in [1.2.4](../1.2.4) |
| `QuadArithmeticBench`, `LargeArrayBench`, `BigDecimalArithmeticBench`, the rest of `BigDecimalConversionBench` | 129 | 1.2.2, 2026-12-08, 20:12: the arithmetic is the same (only unused buffers were removed in 1.2.3); the log is in [1.2.2](../1.2.2) |

The first run was made without `CpuTimeProfiler`, so there is no CPU time for its benchmarks.

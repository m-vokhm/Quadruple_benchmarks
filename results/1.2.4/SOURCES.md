# Quadruple 1.2.4

Assembled from two runs made with the same version of the benchmarks (commit `d199c16`), on the same machine and JVM:

| Benchmarks | Number | Run |
|---|---:|---|
| `assign(BigDecimal)` (long and short values) and `bigDecimalValue()` | 3 | `1.2.4-SNAPSHOT`, 2026-12-11, 15:36, the bytecode is identical to that of tag `v1.2.4` |
| all the others | 152 | `1.2.4-SNAPSHOT`, 2026-12-10, 19:05, a full run made before these conversions were rewritten; the rest of the code under test is the same as in `v1.2.4` |

The logs of both runs are in this directory.

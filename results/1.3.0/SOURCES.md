# Quadruple 1.3.0

One full run of 2026-12-12, 17:22, of tag `v1.3.0` built by `javac`.

`1.3.0_shuffled.*` is a separate run of 2026-12-15, 15:45, of the same version: `QuadShuffledBench` and `BigDecimalShuffledBench`,
which did not exist at the time of the full run. See [SOURCES.md](../1.3.1/SOURCES.md) of 1.3.1.

**`BigDecimal` here is faster than in the results of the previous versions**, by 14-27% in `divide`, `multiply` and `sqrt`
on `NORMAL`, by 16-18% in `doubleValue` and `new_double`, and by 6-21% on the large arrays, though its code,
the JVM and the operands are the same.
The difference is in the preparation of the data: the operands are converted by `Quadruple.bigDecimalValue()`,
which performed a lot of `BigDecimal` arithmetic until it was rewritten in 1.2.4, after the full run
of that version. That affected the way the JIT compiled `BigDecimal` in the same JVM (see below).
A short check on `NORMAL`, ns per operation:

| Build of Quadruple | divide | multiply |
|---|---:|---:|
| 1.2.4-SNAPSHOT of 2026-12-10, the old `bigDecimalValue()` | 232 | 219 |
| 1.2.4-SNAPSHOT of 2026-12-11, the new one | 187 | 191 |
| 1.3.0 | 183 | 187 |

So the times of `BigDecimal` in 1.2.1 - 1.2.4 are overstated, and those of 1.3.0 are to be used
to compare it with `Quadruple`. The times of `Quadruple` are not affected.

## Why the preparation of the data matters

Investigated on 2026-12-13 for `divide` and `multiply` on `NORMAL`. `BigDecimal` rounds its results to 38 digits by a long
division, whose inner loop is `MutableBigInteger.mulsub()`. It contains a condition, whether there is a borrow:

    carry = (product >>> 32) + (((difference & LONG_MASK) > (((~(int)product) & LONG_MASK))) ? 1:0);

On the operands of the benchmark it goes either way almost at random (from 50 : 50 to 66 : 34), so the JIT (C2) compiles it
into a conditional move. The old `bigDecimalValue()` divided other numbers, for which it went the same way in 86% of cases.
The method was compiled with that profile, during the preparation: C2 considers such a condition predictable
and compiles it into a jump. Then, in the benchmark, the processor often mispredicts it.

How it was checked (ns per operation):

| Experiment | divide | multiply |
|---|---:|---:|
| no conversions in this JVM, the operands are read from a file | 184 | 184 |
| the old conversion, its results discarded, the operands are read from the same file | 237 | 229 |
| the same, but `-XX:BlockLayoutMinDiamondPercentage=10` (conditional moves for more predictable conditions) | 191 | 192 |
| no conversions, but `-XX:ConditionalMoveLimit=0` (no conditional moves) | 234 | 220 |

Dropping the profiles of `mulsub()` and the method it is inlined into (`divideMagnitude()`) after the preparation
also removes most of the difference; dropping the compiled code but not the profiles does not.
On `WIDE_EXP` the preparation gave a less biased profile (74%), so there was no such slowdown.

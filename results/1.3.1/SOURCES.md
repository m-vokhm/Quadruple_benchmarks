# Quadruple 1.3.1

One full run of `1.3.1-SNAPSHOT`, 2026-12-15, 15:58, whose bytecode is identical to that of release 1.3.1.

**The arithmetic is to be compared on shuffled operands** (`QuadShuffledBench`, see
[Repeated and shuffled operands](../../README.md#repeated-and-shuffled-operands)). 1.3.1 removed the branches
that the processor can't predict on new data, but can memorize when the same 4096 pairs of operands are processed repeatedly;
so on repeated operands addition, subtraction and multiplication are slower than in 1.3.0, and on new ones they are not.
The same benchmarks for 1.3.0, run right before this one, are in [`../1.3.0/1.3.0_shuffled.*`](../1.3.0).
The arrays of 4M and 8M elements (`LargeArrayBench`) are too long to be memorized, too, and show the same gain.

The code that has not changed since 1.3.0 (conversions, parsing, `BigDecimal`) is 2-7% faster here
than in the results of 1.3.0, obtained on another day: that is the difference between the runs, not between the versions.

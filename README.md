# Compiler Dataflow Analysis in Kotlin

Two implementations of classical compiler dataflow analyses, solved using the
same worklist-based fixed-point algorithm that production compilers use
internally.

## Project Structure

```
├── README.md
├── src/
│   ├── cargo-propagation/
│   │   ├── CargoPropagation.kt              # Railway cargo problem
│   │   └── EXAMPLES.md                      # Worked walkthrough
│   └── reaching-definitions/
│       ├── ReachingDefinitions.kt           # Classic reaching definitions
│       └── EXAMPLES.md                      # Worked walkthrough
└── test/
    ├── cargo-propagation/
    │   └── CargoPropagationTest.kt          # 281-test suite
    └── reaching-definitions/
        └── ReachingDefinitionsTest.kt       # 274-test suite
```

## Background: What Is Dataflow Analysis?

Dataflow analysis is how compilers reason about program behavior without
running the code. Instead of executing every possible path (which may be
infinite due to loops), the compiler computes an abstract summary at each
program point by iterating until the answers stabilize.

Every dataflow analysis is defined by four choices:

| Component      | What it means                                           |
| -------------- | ------------------------------------------------------- |
| **Domain**     | What facts are we tracking? (e.g., sets of definitions) |
| **Direction**  | Forward (entry→exit) or backward (exit→entry)?          |
| **Transfer**   | How does a block transform the facts passing through?   |
| **Join (meet)**| How do we combine facts from multiple incoming paths?   |

### May vs. Must

The join operator determines the flavor of the analysis:

- **May analysis** (join = union): A fact holds if *any* path produces it.
  Answers "could this possibly happen?"
- **Must analysis** (join = intersection): A fact holds only if *every* path
  produces it. Answers "is this guaranteed to happen?"

Both problems in this repo are forward may analyses, so the join is set union.

### The Gen/Kill Transfer Function

Many dataflow analyses use a gen/kill transfer function:

```
out(B) = gen(B) ∪ (in(B) \ kill(B))
```

- **gen(B)**: new facts created by block B
- **kill(B)**: existing facts that block B invalidates

This is monotone (more input facts never produce fewer output facts), which
guarantees convergence.

### The Worklist Algorithm

The naive approach re-scans all edges every round until nothing changes. The
worklist algorithm is smarter: it maintains a queue of blocks whose outputs
changed and only re-processes their successors.

```
initialize all in/out sets
seed worklist with reachable blocks that have non-empty gen

while worklist is not empty:
    pick block B from worklist
    for each successor S of B:
        in(S) = in(S) ∪ out(B)          # join
        if in(S) changed:
            out(S) = transfer(in(S))     # transfer
            if out(S) changed:
                add S to worklist        # propagate
```

This is the same algorithm used in LLVM, GCC, and other production compilers.
It terminates because:

1. Sets can only grow (union as join).
2. The transfer function is monotone.
3. The domain has finite height (bounded by the number of facts).

### BitSet Representation

Production compilers represent dataflow fact sets as bit-vectors (one bit per
fact). This makes union, intersection, and difference O(F/64) using 64-bit
word operations. Both implementations here use `java.util.BitSet` for the same
reason, with all IDs remapped to dense contiguous ranges for direct indexing.

## Problem 1: Cargo Propagation

**Source:** [`src/cargo-propagation/`](src/cargo-propagation/) | **Tests:** [`test/cargo-propagation/`](test/cargo-propagation/)

A railway network of stations connected by one-way tracks. Each station
unloads one cargo type and loads another. Trains start at a designated station
carrying nothing. Determine which cargo types may be aboard a train when it
arrives at each station.

| Compiler concept | Railway analogue       |
| ---------------- | ---------------------- |
| Basic block      | Station                |
| Dataflow fact    | Cargo type             |
| gen              | Loaded cargo           |
| kill             | Unloaded cargo         |
| CFG edge         | Track                  |
| Entry block      | Starting station       |

Transfer: `depart(s) = (arrive(s) \ {unload(s)}) ∪ {load(s)}`

## Problem 2: Reaching Definitions

**Source:** [`src/reaching-definitions/`](src/reaching-definitions/) | **Tests:** [`test/reaching-definitions/`](test/reaching-definitions/)

The textbook compiler dataflow analysis. Given a control flow graph where each
basic block may define (assign to) variables, determine which definitions may
reach the entry of each block.

A definition `d: x = ...` in block A "reaches" block B if there is a path from
A to B along which x is never redefined.

| Compiler concept | Reaching definitions                                |
| ---------------- | --------------------------------------------------- |
| Dataflow fact    | A specific definition (e.g., "d3: x = 10")         |
| gen(B)           | Definitions created in block B                      |
| kill(B)          | All other definitions of variables that B redefines |

Transfer: `out(B) = gen(B) ∪ (in(B) \ kill(B))`

Unlike the cargo problem (scalar gen/kill), reaching definitions has
set-valued gen and kill — a block can define multiple variables and kill many
definitions at once.

Each module includes a worked walkthrough in its
[`EXAMPLES.md`](src/cargo-propagation/EXAMPLES.md).

## Building and Running

Each module is a self-contained compilation unit. No build system required,
just the Kotlin compiler (`kotlinc`).

### Cargo Propagation

```bash
# Run the solution (reads from stdin)
kotlinc src/cargo-propagation/CargoPropagation.kt -include-runtime -d Cargo.jar
echo "3 3
1 10 20
2 20 30
3 30 10
1 2
2 3
3 1
1" | kotlin -classpath Cargo.jar CargoPropagationKt

# Run tests
kotlinc src/cargo-propagation/CargoPropagation.kt \
        test/cargo-propagation/CargoPropagationTest.kt \
        -include-runtime -d CargoTest.jar
kotlin -classpath CargoTest.jar CargoPropagationTestKt
```

### Reaching Definitions

```bash
# Run the solution (reads from stdin)
kotlinc src/reaching-definitions/ReachingDefinitions.kt -include-runtime -d ReachDef.jar
echo "3 2
1 1 1 10
2 1 2 20
3 1 3 10
1 2
2 3
1" | kotlin -classpath ReachDef.jar ReachingDefinitionsKt

# Run tests
kotlinc src/reaching-definitions/ReachingDefinitions.kt \
        test/reaching-definitions/ReachingDefinitionsTest.kt \
        -include-runtime -d ReachDefTest.jar
kotlin -J-Xmx512m -classpath ReachDefTest.jar ReachingDefinitionsTestKt
```

## Testing

Both modules include comprehensive test suites:

- **Hand-verified unit tests** covering all graph topologies (chains, cycles,
  diamonds, fan-out/in, self-loops, unreachable blocks, etc.)
- **Brute-force BFS oracle** that explores every reachable state explicitly
  (exponential but correct by construction)
- **Naive fixed-point oracle** using HashSets and round-robin edge scanning
  (same math, different implementation — catches BitSet/index bugs)
- **Randomized stress tests** cross-checked against oracles (200 small + 50
  medium per module)
- **Performance benchmarks** on large graphs with timing assertions

## Complexity

Both solutions share the same asymptotic behavior:

| Metric | Bound                    |
| ------ | ------------------------ |
| Time   | O((N + E) × F² / 64)    |
| Space  | O((N + E) + N × F / 64) |

Where N = nodes (stations/blocks), E = edges (tracks/CFG edges), F = dataflow
facts (cargo types or definitions). The `/64` factor comes from BitSet
word-level operations.

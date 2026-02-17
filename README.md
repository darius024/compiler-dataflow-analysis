# Compiler Dataflow Analysis in Kotlin

Two implementations of classical compiler dataflow analyses, solved using the
same worklist-based fixed-point algorithm that production compilers use
internally.

## Background: What Is Dataflow Analysis?

Dataflow analysis is how compilers reason about program behavior without
running the code. Instead of executing every possible path (which may be
infinite due to loops), the compiler computes an abstract summary at each
program point by iterating until the answers stabilize.

Every dataflow analysis is defined by four choices:

| Component          | What it means                                           |
| ------------------ | ------------------------------------------------------- |
| **Domain**         | What facts are we tracking? (e.g., sets of definitions) |
| **Direction**      | Forward (entry→exit) or backward (exit→entry)?          |
| **Transfer**       | How does a block transform the facts passing through?   |
| **Join (meet)**    | How do we combine facts from multiple incoming paths?   |

### May vs. Must

The join operator determines the flavor of the analysis:

- **May analysis** (join = union): A fact holds if *any* path produces it.
  Answers the question "could this possibly happen?"
- **Must analysis** (join = intersection): A fact holds only if *every* path
  produces it. Answers "is this guaranteed to happen?"

Both problems in this repo are forward may analyses, so the join is set union.

### The Gen/Kill Transfer Function

Many dataflow analyses use a "gen/kill" transfer function:

```
out(B) = gen(B) ∪ (in(B) \ kill(B))
```

- **gen(B)**: new facts created by block B
- **kill(B)**: existing facts that block B invalidates

This is monotone (more input facts → more output facts, never fewer), which
guarantees convergence.

### The Worklist Algorithm

The naive approach re-scans all edges every round until nothing changes. The
worklist algorithm is smarter: it maintains a queue of blocks whose outputs
changed and only re-processes their successors.

```
initialize all in/out sets
seed the entry block
add entry to worklist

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

Each fact can flip from absent to present at most once per block, giving a
worst-case bound of O(B × F) worklist iterations, where B = blocks and
F = facts.

### BitSet Representation

Production compilers represent dataflow fact sets as bit-vectors (one bit per
fact). This makes union, intersection, and difference O(F/64) using 64-bit
word operations. Both implementations here use `java.util.BitSet` for the same
reason, with all IDs remapped to dense contiguous ranges for direct indexing.

## Problem 1: Railway Cargo Propagation

**Directory:** `cargo-propagation/`

A railway network of stations connected by one-way tracks. Each station
unloads one cargo type and loads another. Trains start at a designated station
carrying nothing. Determine which cargo types may be aboard a train when it
arrives at each station.

This maps directly to dataflow analysis:

| Compiler concept | Railway analogue       |
| ---------------- | ---------------------- |
| Basic block      | Station                |
| Dataflow fact    | Cargo type             |
| gen              | Loaded cargo           |
| kill             | Unloaded cargo         |
| CFG edge         | Track                  |
| Entry block      | Starting station       |

The transfer function is:

```
depart(s) = (arrive(s) \ {unload(s)}) ∪ {load(s)}
```

Each station has exactly one gen and one kill element, making it a special case
of the general gen/kill framework.

## Problem 2: Reaching Definitions

**Directory:** `reaching-definitions/`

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
| Join             | Union (may analysis)                                |

The transfer function is:

```
out(B) = gen(B) ∪ (in(B) \ kill(B))
```

Here gen and kill are full sets (a block may define multiple variables and thus
kill many definitions at once), unlike the cargo problem where each station
has a single gen/kill element.

### Input Format

```
B E                                       # blocks, edges
blockId numDefs [defId varId]*            # one line per block
from to                                   # one line per edge
entryBlockId
```

## Building and Running

Each directory is a self-contained compilation unit. No build system required,
just the Kotlin compiler.

### Cargo Propagation

```bash
cd cargo-propagation

# compile
kotlinc CargoPropagation.kt -include-runtime -d Cargo.jar

# run (reads from stdin)
echo "3 3
1 10 20
2 20 30
3 30 10
1 2
2 3
3 1
1" | kotlin -classpath Cargo.jar CargoPropagationKt

# run tests
kotlinc CargoPropagation.kt CargoPropagationTest.kt -include-runtime -d CargoTest.jar
kotlin -classpath CargoTest.jar CargoPropagationTestKt
```

### Reaching Definitions

```bash
cd reaching-definitions

# compile
kotlinc ReachingDefinitions.kt -include-runtime -d ReachDef.jar

# run (reads from stdin)
echo "3 2
1 1 1 10
2 1 2 20
3 1 3 10
1 2
2 3
1" | kotlin -classpath ReachDef.jar ReachingDefinitionsKt

# run tests
kotlinc ReachingDefinitions.kt ReachingDefinitionsTest.kt -include-runtime -d ReachDefTest.jar
kotlin -classpath ReachDefTest.jar ReachingDefinitionsTestKt
```

## Testing

Both problems include comprehensive test suites:

- **Hand-verified unit tests** covering all graph topologies (chains, cycles,
  diamonds, fan-out/in, self-loops, unreachable blocks, etc.)
- **Brute-force BFS oracle** that explores every reachable state explicitly
  (exponential but correct by construction)
- **Naive fixed-point oracle** using HashSets and round-robin edge scanning
  (same math, different implementation — catches BitSet/index bugs)
- **200 small randomized tests** cross-checked against both oracles
- **50 medium randomized tests** cross-checked against the naive oracle
- **Performance tests** on large graphs (thousands of blocks) with timing

## Complexity

Both solutions share the same asymptotic behavior:

| Metric | Bound                          |
| ------ | ------------------------------ |
| Time   | O((B + E) × F² / 64)          |
| Space  | O((B + E) + B × F / 64)       |

Where B = blocks/stations, E = edges/tracks, F = dataflow facts (cargo types
or definitions). The `/64` factor comes from BitSet word-level operations.

# Reaching Definitions: Worked Example

## If-Then-Else

A control flow graph representing:

```kotlin
val x = 5           // block 1: d1 defines x
if (condition) {
    x = 10          // block 2: d2 defines x
} else {
    y = 20          // block 3: d3 defines y
}
// merge point       // block 4: no definitions
use(x, y)
```

### Setup

```
Block 1 (entry): d1 defines variable x (var 10)
Block 2:         d2 defines variable x (var 10)
Block 3:         d3 defines variable y (var 20)
Block 4:         no definitions (merge point)

Edges: 1→2, 1→3, 2→4, 3→4
```

### Input

```
4 4
1 1 1 10
2 1 2 10
3 1 3 20
4 0
1 2
1 3
2 4
3 4
1
```

### Gen/Kill Computation

```
Block 1: gen={d1}, kill={d2}    (d2 also defines var x)
Block 2: gen={d2}, kill={d1}    (d1 also defines var x)
Block 3: gen={d3}, kill={}      (d3 defines y; no other y-defs exist)
Block 4: gen={},   kill={}      (no definitions)
```

### Trace

```
Initialize: out(B) = gen(B) for all reachable blocks
  out(1) = {d1}, out(2) = {d2}, out(3) = {d3}, out(4) = {}
  Worklist: [1, 2, 3]

Process block 1 → successors [2, 3]:
  in(2) = {} ∪ {d1} = {d1}     (changed)
    out(2) = {d2} ∪ ({d1} \ {d1}) = {d2}     (same as init, no re-enqueue)
  in(3) = {} ∪ {d1} = {d1}     (changed)
    out(3) = {d3} ∪ ({d1} \ {}) = {d1,d3}    (changed! re-enqueue 3)

Process block 2 → successor [4]:
  in(4) = {} ∪ {d2} = {d2}     (changed)
    out(4) = {} ∪ ({d2} \ {}) = {d2}         (changed! re-enqueue 4)

Process block 3 → successor [4]:
  in(4) = {d2} ∪ {d1,d3} = {d1,d2,d3}       (changed)
    out(4) = {} ∪ ({d1,d2,d3} \ {}) = {d1,d2,d3}

Worklist empty → fixed point reached.
```

### Output

```
1:
2: 1
3: 1
4: 1 2 3
```

### Why This Matters to a Compiler

At block 4 (the merge point), both d1 (`x = 5`) and d2 (`x = 10`) reach.
This tells the compiler:

- **Constant propagation is impossible** for x at this point — it could be 5
  or 10 depending on which branch executed.
- **d3 (`y = 20`) also reaches** — y has a known value (only one definition
  reaches), so the compiler *can* fold `y` into a constant.

If the code instead had `y = 30` in block 2, then both d3 and a new d4 would
reach block 4 for variable y, and constant propagation would fail for y too.

# Worked Examples

Two end-to-end walkthroughs showing the algorithms in action.

---

## 1. Cargo Propagation: Diamond Network

A simple railway where two routes merge at a destination.

### Setup

```
Station 1 (entry): unload=99  load=A     "loads apples"
Station 2:         unload=99  load=B     "loads bananas"
Station 3:         unload=99  load=C     "loads coal"
Station 4:         unload=99  load=D     "loads diesel"

Tracks: 1→2, 1→3, 2→4, 3→4
```

None of the unloads match anything being carried (99 is never loaded), so
nothing gets killed. All cargo accumulates.

### Input

```
4 4
1 99 1
2 99 2
3 99 3
4 99 4
1 2
1 3
2 4
3 4
1
```

### Trace

```
Worklist: [1]

Process station 1:
  arrive(1) = {}               (entry, nothing arrives)
  depart(1) = {} - {99} ∪ {A} = {A}
  → propagate {A} to stations 2 and 3

Process station 2:
  arrive(2) = {A}              (from station 1)
  depart(2) = {A} - {99} ∪ {B} = {A,B}
  → propagate {A,B} to station 4

Process station 3:
  arrive(3) = {A}              (from station 1)
  depart(3) = {A} - {99} ∪ {C} = {A,C}
  → propagate {A,C} to station 4

Process station 4:
  arrive(4) = {A,B} ∪ {A,C} = {A,B,C}
  depart(4) = {A,B,C} - {99} ∪ {D} = {A,B,C,D}
  → no successors, done

Worklist empty → fixed point reached.
```

### Output

```
1:
2: 1
3: 1
4: 1 2 3
```

Station 4 sees cargo from both branches. This is the "may" semantics: cargo A
might arrive via either the left or right path, so it appears in the result.

### What if station 2 kills cargo A?

Change station 2 to `unload=A, load=B`:

```
Process station 2:
  arrive(2) = {A}
  depart(2) = {A} - {A} ∪ {B} = {B}     ← A is killed!
  → propagate {B} to station 4

Process station 4:
  arrive(4) = {B} ∪ {A,C} = {A,B,C}     ← A still arrives via station 3
```

Even though the left branch kills A, the right branch preserves it. The union
join means A still reaches station 4. A compiler would see this as: "variable A
*might* still be live at station 4, depending on which path executes."

---

## 2. Reaching Definitions: If-Then-Else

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

### Gen/Kill computation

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

### Why this matters to a compiler

At block 4 (the merge point), both d1 (`x = 5`) and d2 (`x = 10`) reach.
This tells the compiler:

- **Constant propagation is impossible** for x at this point — it could be 5
  or 10 depending on which branch executed.
- **d3 (`y = 20`) also reaches** — y has a known value (only one definition
  reaches), so the compiler *can* fold `y` into a constant.

If the code instead had `y = 30` in block 2, then both d3 and a new d4 would
reach block 4 for variable y, and constant propagation would fail for y too.

---

## How the two problems relate

Both examples use the exact same algorithm:

1. Parse the graph and compute gen/kill for each node
2. Initialize all reachable nodes with `out = gen`
3. Run the worklist until convergence

The only difference is the transfer function:

| | Cargo Propagation | Reaching Definitions |
|---|---|---|
| **gen** | Single cargo type loaded | Set of definitions created |
| **kill** | Single cargo type unloaded | All other defs of same variables |
| **Transfer** | `(in \ {kill}) ∪ {gen}` | `gen ∪ (in \ kill)` |

The math is identical — it's just that the cargo problem has scalar gen/kill
while reaching definitions has set-valued gen/kill.

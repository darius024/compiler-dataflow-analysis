# Cargo Propagation: Worked Example

## Diamond Network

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

Process station 4:
  arrive(4) = {B} ∪ {A,C} = {A,B,C}     ← A still arrives via station 3
```

Even though the left branch kills A, the right branch preserves it. The union
join means A still reaches station 4. A compiler would see this as: "variable A
*might* still be live at this point, depending on which path executes."

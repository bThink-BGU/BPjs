# Compact states during verification (#249, #257)

## Goal

Use much less memory for states during verification, with the same results. This covers the visited states (#249) and the states of the current DFS path (#257).

## Approaches

| Approach | Memory | Results |
|---|---|---|
| **Exact differences (chosen)** | Small | Same as today |
| Share function code only | Saves up to 27% (done in #252) | Same as today |
| Keep hashes only | Smallest | A collision can hide a violation |

## Design

`BProgramSnapshotVisitedStateStore`, the default store, gets a new implementation with the same API. The previous one, which kept live objects, is removed. `getStates()` rebuilds the states when called.

**Storing a state**

1. Serialize it, with b-threads sorted by name, so that equal states usually have equal bytes.
2. Keep the difference from the first stored state, using the encoding from #252. Function code is shared in memory, not stored.
3. File it under a 64-bit hash of the state.

**Looking up a state**

1. Find stored states with the same hash. If there are none, the state is new.
2. If the bytes are the same, it was visited.
3. Otherwise, rebuild the stored state and compare using `equals`, as today.

States that cannot be serialized are kept as live objects. Today this can only happen in states that the verifier never copies, such as final ones.

**The current path.** The verifier, the trace, and the store share the compact forms (`SavedStates`), so each state is serialized once.

- Only the start state and the last state of the path are live objects. When the search goes deeper, the previous one is released.
- The start state may differ from its copies, e.g. if it refers to `bp.eventSets`, so comparing it with its copy would change the state count.
- A state that the caller still holds is not rebuilt.
- When the search returns to a state, it is rebuilt for each event left to try. This was also done before, since every event needs its own copy.
- Cycles are found by comparing hashes first, and then as in the store.
- `ExecutionTrace.Entry.getState()` rebuilds the state when called, so custom inspections and listeners keep working. `getHotBThreadNames()` is new, and lets inspections check a cycle without rebuilding its states.
- This works with any `VisitedStateStore`. Stores other than the default one do not share the compact forms.

**Hash.** Today's hash ignores local variables and position. The store uses its own hash, which adds the position, local variables, and variables captured by functions, up to a fixed depth. Equal states must have equal hashes, so it ignores whatever `StructuralComparator` ignores, such as the order of properties and of `Set` items. `BThreadSyncSnapshot.hashCode` does not change, since b-threads are kept in hash sets while their objects may still change.

## Measurements

"Before" is #252 and #255 merged, without this change. Time is the best of three runs. Peak is the most heap used during the search.

| Program | States | Time, before | After | Peak, before | After |
|---|---|---|---|---|---|
| 3 counters | 343 | 595 ms | 631 ms | 8.1 MB | 0.3 MB |
| 2 counters, 300 global functions | 100 | 712 ms | 592 ms | 24.5 MB | 1.3 MB |
| 2 counters, 2,000 global objects | 100 | 1,228 ms | 835 ms | 61.0 MB | 2.5 MB |
| Cyclic, 4 b-threads | 625 | 2,381 ms | 1,823 ms | 16.8 MB | 0.8 MB |
| Dining philosophers (4) | 118 | 423 ms | 485 ms | 4.8 MB | 0.3 MB |
| Hot cycles, 3 b-threads | 343 | 802 ms | 759 ms | 8.5 MB | 0.5 MB |
| Events with data, 3 b-threads | 343 | 824 ms | 778 ms | 8.8 MB | 0.7 MB |

- The number of states and edges, and the kinds of violations, are the same.
- The finer hash is required. In a prototype, the cyclic program rebuilt 46,891 states and took 26 s with today's hash. With the finer hash it rebuilt 36.

## Limits

- Custom inspections that call `getState()` on all states of a cycle are slower, since the states are rebuilt.
- `BThreadSnapshotVisitedStateStore` still keeps live objects.
## Tests

- The existing `StateStoreTests`.
- The same states, edges, and violations as a simple store that keeps live objects, on the sample programs and on those of #250, #251, and #254.
- Equal states have equal hashes: sets filled in different orders, `0` and `0.0`, and copied states.
- States with the same hash that are not equal are kept apart.
- A final state that cannot be serialized.
- `clear()` allows using the store for another program.
- The states of the path are not kept live, except for the first and the last.
- In every violation found, triggering the events of the trace leads to the states in it.

## Delivery

One PR for #249 and #257, opened after #252, #253, and #255 are merged.

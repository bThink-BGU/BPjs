# Compact visited-state store (#249)

## Goal

Use much less memory for visited states during verification, with the same results.

Not a goal: reducing the memory of the current DFS path (see [Limits](#limits)).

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

The verifier looks up a state and then stores it, so the last serialized state is kept to avoid repeating the work.

**Hash.** Today's hash ignores local variables and position. The store uses its own hash, which adds the position, local variables, and variables captured by functions, up to a fixed depth. Equal states must have equal hashes, so it ignores whatever `StructuralComparator` ignores, such as the order of properties and of `Set` items. `BThreadSyncSnapshot.hashCode` does not change, since b-threads are kept in hash sets while their objects may still change.

## Measurements

On #252 and #255 merged. "Live" is the previous implementation. Time is the best of four runs. Peak is the most heap used during the search.

| Program | States | Time, live | Compact | Peak, live | Compact |
|---|---|---|---|---|---|
| 3 counters | 343 | 553 ms | 612 ms | 5.7 MB | 0.7 MB |
| 2 counters, 300 global functions | 100 | 574 ms | 701 ms | 24.4 MB | 6.6 MB |
| 2 counters, 2,000 global objects | 100 | 1,095 ms | 1,153 ms | 62.5 MB | 15.1 MB |
| Cyclic, 4 b-threads | 625 | 2,099 ms | 2,175 ms | 19.2 MB | 17.0 MB |
| Dining philosophers (4) | 118 | 346 ms | 426 ms | 4.9 MB | 4.4 MB |

- Both stores found the same number of states and edges.
- With a 400 MB heap, 3 counters with 300 global functions finished using the compact store (2,197 states). The live store ran out of memory after 1,580.
- The compact store is slower since it serializes each state that the search reaches.
- Times include serializing a state once for all of its events, instead of once per event. This makes both stores 4% to 11% faster.
- The finer hash is required. In a prototype, the cyclic program rebuilt 46,891 states and took 26 s with today's hash. With the finer hash it rebuilt 36.
## Limits

The verifier keeps the states of the current path as live objects, for detecting cycles and reporting violations. This is separate from the store, so programs with long paths save less at the peak:

| Program | Longest path held during the search (varies between runs) | States |
|---|---|---|
| 3 counters | 19 | 343 |
| Cyclic, 4 b-threads | 466 | 625 |

Compacting the path changes `DfsBProgramVerifier` and the execution traces, so it should be a separate issue.

## Tests

- The existing `StateStoreTests`.
- The same states, edges, and violations as a simple store that keeps live objects, on the sample programs and on those of #250, #251, and #254.
- Equal states have equal hashes: sets filled in different orders, `0` and `0.0`, and copied states.
- States with the same hash that are not equal are kept apart.
- A final state that cannot be serialized.
- `clear()` allows using the store for another program.

## Delivery

One PR for #249, opened after #252, #253, and #255 are merged.

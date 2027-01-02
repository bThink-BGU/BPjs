# Serialization optimizations: design

Issues: [#248](https://github.com/bThink-BGU/BPjs/issues/248), [#26](https://github.com/bThink-BGU/BPjs/issues/26), [#215](https://github.com/bThink-BGU/BPjs/issues/215). Branch: `serialization-optimizations`.

## Why

- Saved snapshots and functions carry a full copy of the program's globals. A one-line function takes as much space as all the globals together.
- Every copy made by the verifier or by `bp.fork` also duplicates the code of every reachable function.

## Goals

1. Let client code save snapshots, b-threads and functions as differences from a baseline, and get back exactly what was written.
2. Share function code between copies made inside one process.

## Not in this PR

- The visited-state store, the finer state hash, and removing the failing second check in `BThreadSyncSnapshot.equals()`. These are verifier work and go in the PR for [#249](https://github.com/bThink-BGU/BPjs/issues/249).
- Making copying faster. Any speedup is a bonus.

## Must not happen

- Existing methods must keep their format. Bytes saved before this change must still load.
- Verification results must not change.
- A wrong or damaged baseline must never produce a snapshot.

## Part 1: saving against a baseline (#248)

### API

```java
BProgramSyncSnapshot start = bprog.setup();
BProgramIO io = new BProgramIO(bprog);
SerializationBaseline base = io.captureBaseline();

byte[] saved = io.serialize(snapshot, base);
BProgramSyncSnapshot restored = io.deserialize(saved, base);

byte[] bt = io.serializeBThread(bthread, base);
BThreadSyncSnapshot restoredBt = io.deserializeBThread(bt, dataStore, base);

byte[] fn = io.serializeFunction(function, base);
Function restoredFn = io.deserializeFunction(fn, base);

// Keep the baseline next to the saved data, for example once per file.
byte[] baseBytes = base.toBytes();
SerializationBaseline loaded = SerializationBaseline.fromBytes(baseBytes);
```

The current methods, without a baseline, stay as they are. `captureBaseline()` before `setup()` throws `IllegalStateException`. Capturing it later than setup is allowed: results are still exact, but the savings may be smaller.

### Baseline contents

The baseline holds the serialized global scope in two forms: as it is after setup, and after one copy (serialize, then deserialize).

Both are needed because the first copy changes how Rhino's built-in function properties are written. With 300 global functions (205,462 bytes):

| Compared | Difference |
|---|---|
| Original and first copy | 102,709 bytes |
| Any two later copies | 6 bytes |

States from a normal run match the first form. States from the verifier, which are copies, should match the second.

### Writing

1. Find the global scope by following parent scopes from a b-thread's scope, or from the function. With no b-threads, use the program's global scope.
2. Write that scope first, then the same content as today. B-threads are written in name order.
3. Encode the bytes against each form of the baseline and keep the smaller result.

After a fork, b-threads in one snapshot can have different copies of the global scope. The first one is written at the start and the others where they are reached. This stays correct and only affects size.

### Encoding

The output is a list of "copy this range of the baseline" and "insert these bytes" steps. Matching finds 16-byte blocks anywhere in the baseline, so content that moved still matches.

Java streams refer to earlier objects by number, so one new object changes most references after it (18,474 of 20,026 in one test). References are therefore encoded separately, as errors from a prediction based on earlier shifts.

Each saved item starts with a format version, a SHA-256 fingerprint of the baseline, which form was used, and the length and CRC32 of the full bytes.

### Errors

| Case | Result |
|---|---|
| Different baseline | `IllegalArgumentException` that says the baseline does not match |
| Damaged data, or an unknown version | `StreamCorruptedException` |

## Part 2: sharing function code (#26, #215)

Rhino 1.9.1 keeps a function's code in `JSDescriptor` and `InterpreterData`. When copying inside one process, the stream writes a number in place of each such object, and the reader puts the same object back.

- The table of numbers belongs to a single copy operation and is dropped afterwards. It therefore cannot leak, even when a program creates code at runtime.
- It is used by `BProgramSyncSnapshotCloner`, `ForkStatement.cloneBThreadData` and the fork path in `BProgramSyncSnapshot`.
- Saved bytes never use it, because they may be read by another process. They still contain the code, and the baseline removes the repetition.

Rhino caches the strings of tagged templates inside the code. Sharing it changed the behaviour of a test program, so functions that use tagged templates, or contain one that does, are still copied.

## Approaches considered

| Question | Chosen | Not chosen |
|---|---|---|
| Globals | Difference from a baseline | Leaving them out: wrong results when programs change globals (table in #248) |
| Existing methods | New methods that take a baseline | Changing the format: breaks saved data, and slows the verifier for no gain |
| Difference | Blocks matched anywhere | Same position only: one added global makes everything after it differ |
| Code table | One per copy | One per program: grows for as long as the program lives |
| Order of work | Store in its own PR | One PR for everything: too big, and not directly related |

## Measurements

Bytes for one snapshot, with the final code:

| Program | Today | Saved, normal run | Saved, from the verifier |
|---|---|---|---|
| Two counters | 9,474 | 8,082 | 7,923 |
| Same, and 300 global functions | 209,621 | 2,443 | 9,170 |
| Same, and 2,000 global objects | 191,421 | 6,478 | 6,406 |
| Dining philosophers (3) | 18,005 | 6,408 | 6,530 |
| Maze `complex` | 49,455 | 17,923 | 18,797 |

Saving and loading with a baseline takes 1.4-1.8 times as long as without one. Copies that share code took 5-28% less time than today. Large programs were not measured.

## Tests

1. **Same behaviour:** for the seven programs in #248, explore every order of events, copying at each step once as today and once through a baseline. The traces must be the same.
2. **Same results with shared code:** state and edge counts for existing verification programs, plus fork and tagged-template programs.
3. **Exact bytes:** encoding and decoding random and edge-case inputs (empty, shorter than a block, nothing in common) gives back the input.
4. **Size:** with 300 global functions, a snapshot from a normal run and one from the verifier must each take less than 10% of today's size.
5. **Functions:** a saved function that reads a global returns the value that global had when it was saved.
6. **Errors:** wrong baseline, damaged data, and capture before setup.
7. **Another program instance:** load the baseline and data from bytes into a new `BProgram`. Reading in a separate process is checked once by hand.
8. The existing test suite passes.

## Left to the builder

Class layout inside `bprogramio`, the exact byte layout, and how the baseline's block index is cached. Public methods get Javadoc, and the change is listed in a new `changelog-2026.md`.

# Changelog for 2026

## 2026-12

* :arrow_up: Verification uses less memory, since `BProgramSnapshotVisitedStateStore` (the default) keeps visited states as differences. It may take about 20% longer. `getStates()` now returns copies. ([#249](https://github.com/bThink-BGU/BPjs/issues/249))
* :arrow_up: Verification serializes each state once, instead of once per event.
* :sparkles: Snapshots, b-threads and functions can be saved without repeating the global scope: pass the result of `BProgramIO::captureBaseline` when saving and when loading. ([#248](https://github.com/bThink-BGU/BPjs/issues/248))
* :sparkles: `BProgramIO` can save single functions.
* :arrow_up: Copies made during verification and by `bp.fork` share function code. ([#26](https://github.com/bThink-BGU/BPjs/issues/26), [#215](https://github.com/bThink-BGU/BPjs/issues/215))
* :sparkles: `SerializationStubber::canStub` lets stubbers skip objects.
* :bug: Verification no longer misses violations when b-threads differ only in the contents of a `Set`, `Map`, `Date`, typed array, or similar object. ([#254](https://github.com/bThink-BGU/BPjs/issues/254))
* :bug: Verification no longer misses violations when b-threads differ only in values captured by functions. ([#251](https://github.com/bThink-BGU/BPjs/issues/251))
* :bug: `Map` objects, typed arrays, and other built-in objects keep working after b-threads are copied during verification. ([#254](https://github.com/bThink-BGU/BPjs/issues/254))
* :bug: Verification recognizes repeated states of b-threads that sync inside `for...in` loops, so it scans fewer states and can finish on cyclic programs. ([#250](https://github.com/bThink-BGU/BPjs/issues/250))
* :arrow_up: B-programs with many b-threads that share a name run faster. ([#250](https://github.com/bThink-BGU/BPjs/issues/250))

[Earlier Changes](changelog-2025.md)

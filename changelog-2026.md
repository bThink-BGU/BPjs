# Changelog for 2026

## 2026-12

* :sparkles: Snapshots, b-threads and functions can be saved without repeating the global scope: pass the result of `BProgramIO::captureBaseline` when saving and when loading. ([#248](https://github.com/bThink-BGU/BPjs/issues/248))
* :sparkles: `BProgramIO` can save single functions.
* :arrow_up: Copies made during verification and by `bp.fork` share function code. ([#26](https://github.com/bThink-BGU/BPjs/issues/26), [#215](https://github.com/bThink-BGU/BPjs/issues/215))
* :sparkles: `SerializationStubber::canStub` lets stubbers skip objects.

[Earlier Changes](changelog-2025.md)

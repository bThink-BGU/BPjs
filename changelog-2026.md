# Changelog for 2026

## 2026-12

* :bug: Verification recognizes repeated states of b-threads that sync inside `for...in` loops, so it scans fewer states and can finish on cyclic programs. ([#250](https://github.com/bThink-BGU/BPjs/issues/250))
* :arrow_up: B-programs with many b-threads that share a name run faster. ([#250](https://github.com/bThink-BGU/BPjs/issues/250))

[Earlier Changes](changelog-2025.md)

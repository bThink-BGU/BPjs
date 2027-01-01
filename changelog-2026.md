# Changelog for 2026

## 2026-12

* :bug: Verification recognizes repeated states of b-threads that sync inside `for...in` loops, so it scans fewer states and can finish on cyclic programs. ([#250](https://github.com/bThink-BGU/BPjs/issues/250))
* :arrow_up: B-programs with many b-threads that share a name are analyzed faster. ([#250](https://github.com/bThink-BGU/BPjs/issues/250))

### 2026-09

* :arrows_counterclockwise: Java primitive types are exposed as primitive JS types. Rhino 1.9.1 changed that in certain cases, so this update changes it back.

### 2026-04

* :tada: Loggers correctly distinguish between printing and array and printing a message with array of argument ([#241](https://github.com/bThink-BGU/BPjs/issues/241) (thanks @Codergoterrors)
* :sparkles: Added methods for checking loggin level from JS: `bp.log.isLevelEnabled(levelName)`
* :sparkles: Refactored the logging mechanism tom make new loggers easier.
* :arrow_up: `bp.log.setLevel` is more lenient about level names (e.g. users can use `Info` and `info` which would both yield `LogLevel.Info`.
* :sparkles: Added CLAUDE.md.

### 2026-03

* :arrow_up: :tada: Upgraded to Rhino 1.9.1. Now supporting modern JS structures, such as arrow functions for bthreads ([#240](https://github.com/bThink-BGU/BPjs/issues/240)).


[Earlier Changes](changelog-2025.md)

Legend:
* :arrows_counterclockwise: Change
* :sparkles: New feature
* :tada: New feature, but more exciting
* :part_alternation_mark: Refactor (turns out this sign is called "part alternation mark" and not "weird 'M'", so it fits).
* :put_litter_in_its_place: Deprecation
* :arrow_up: Upgrade
* :bug: Bug fix

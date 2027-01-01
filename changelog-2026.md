# Changelog for 2026

## 2026-12

* :bug: Verification no longer misses violations when b-threads differ only in the contents of a `Set`, `Map`, `Date`, typed array, or similar object. ([#254](https://github.com/bThink-BGU/BPjs/issues/254))
* :bug: Verification no longer misses violations when b-threads differ only in values captured by functions. ([#251](https://github.com/bThink-BGU/BPjs/issues/251))
* :bug: `Map` objects, typed arrays, and other built-in objects keep working after b-threads are copied during verification. ([#254](https://github.com/bThink-BGU/BPjs/issues/254))
* :bug: Built-in functions keep their identity when a state is copied. Before, `x === Math.max` became `false` after a sync in verification.
* :bug: Equal b-threads that differed only in their changes to `bp.store` are merged once these are applied, as other equal b-threads are.
* :bug: Verification recognizes repeated states of b-programs that use serializable Java objects without an `equals` method.
* :bug: Verification recognizes repeated states of b-threads that sync inside `for...in` loops, so it scans fewer states and can finish on cyclic programs. ([#250](https://github.com/bThink-BGU/BPjs/issues/250))
* :arrow_up: B-programs with many b-threads that share a name are analyzed faster. ([#250](https://github.com/bThink-BGU/BPjs/issues/250))
* :bug: A warning is logged when two b-threads cannot be compared, for example since they hold an object that cannot be serialized. Before, they silently counted as different. A warning is also logged when they can be compared only by their serialized form. ([#269](https://github.com/bThink-BGU/BPjs/issues/269))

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

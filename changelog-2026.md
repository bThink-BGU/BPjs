# Changelog for 2026

## 2026-12

* :bug: A failed `bp.ASSERT` in the top-level code of a b-program is a failed assertion, named `---init_code`; it was reported as an error. A failed `bp.ASSERT` that JavaScript catches and throws again is a failed assertion too; in a b-thread it was thrown out of the run or the verification.
* :bug: A b-thread registered with data (`bp.registerBThread(name, data, func)`) can call `bp.fork()` before its first synchronization point. Before, this failed with a `NullPointerException`.
* :bug: A failed `bp.ASSERT` in an interrupt handler fails the run, and is a violation in verification. Before, it was ignored.
* :bug: Calling `bp.fork` in an interrupt handler, or anywhere else outside of a b-thread, is reported as an error. Before, it threw a `ContinuationPending` out of the run.
* :bug: `BProgramRunnerListener.bthreadDone` is not called for a b-thread that failed an assertion.
* :bug: A JavaScript error or a Java exception in an interrupt handler is reported to the listeners, and as a violation in verification. Before, a JavaScript error was thrown out of the run or the verification, and a Java exception was ignored.
* :bug: `BProgramRunnerListener.bthreadDone` is called for every b-thread that runs to completion. Before, it was not called for b-threads that ended with changes to `bp.store`, or before their first synchronization point. ([#266](https://github.com/bThink-BGU/BPjs/issues/266))
* :bug: Calling `bp.setInterruptHandler` in an interrupt handler is reported as an error. Before, it failed silently. ([#267](https://github.com/bThink-BGU/BPjs/issues/267))
* :bug: In an interrupt handler, `bp.store` is the store of the running program: the handler reads current values, and its changes are applied at the next synchronization point. Before, it read the initial store and its changes were lost. ([#264](https://github.com/bThink-BGU/BPjs/issues/264))
* :sparkles: `StorageModificationStrategy.eventSelected` can modify the b-program store when an event is selected, before any b-thread is interrupted or resumed. The step runs inside a Rhino context, so it can run JavaScript; that JavaScript cannot use `bp.store`, and a failed `bp.ASSERT` in it is a failed assertion. The other methods of the strategy are now optional. ([#258](https://github.com/bThink-BGU/BPjs/issues/258))
* :bug: An event that interrupts a b-thread removes it from the b-program also when the b-thread's hash code changed since it synchronized, for example when the event step changed its data. ([#258](https://github.com/bThink-BGU/BPjs/issues/258))
* :arrow_up: Verification uses much less memory, since visited states and the states of the current path are kept as differences. `BProgramSnapshotVisitedStateStore.getStates()` and `ExecutionTrace.Entry.getState()` may now return a new copy on each call. ([#249](https://github.com/bThink-BGU/BPjs/issues/249), [#257](https://github.com/bThink-BGU/BPjs/issues/257))
* :put_litter_in_its_place: Removed the `--full-state-storage` commandline switch.
* :sparkles: `ExecutionTrace.Entry.getHotBThreadNames()` lets inspections check for hot b-threads without rebuilding states.
* :sparkles: Snapshots, b-threads and functions can be saved without repeating the global scope: pass the result of `BProgramIO::captureBaseline` when saving and when loading. ([#248](https://github.com/bThink-BGU/BPjs/issues/248))
* :sparkles: `BProgramIO` can save single functions.
* :arrow_up: Copies made during verification and by `bp.fork` share function code. ([#26](https://github.com/bThink-BGU/BPjs/issues/26), [#215](https://github.com/bThink-BGU/BPjs/issues/215))
* :sparkles: `SerializationStubber::canStub` lets stubbers skip objects.
* :bug: Verification no longer misses violations when b-threads differ only in the contents of a `Set`, `Map`, `Date`, typed array, or similar object. ([#254](https://github.com/bThink-BGU/BPjs/issues/254))
* :bug: Verification no longer misses violations when b-threads differ only in values captured by functions. ([#251](https://github.com/bThink-BGU/BPjs/issues/251))
* :bug: `Map` objects, typed arrays, and other built-in objects keep working after b-threads are copied during verification. ([#254](https://github.com/bThink-BGU/BPjs/issues/254))
* :bug: Verification and `bp.fork` no longer fail when a b-thread holds a Java `List`, `Map`, or array. ([#261](https://github.com/bThink-BGU/BPjs/issues/261))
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

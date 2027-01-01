package il.ac.bgu.cs.bp.bpjs.model;

import il.ac.bgu.cs.bp.bpjs.BPjs;
import il.ac.bgu.cs.bp.bpjs.analysis.DfsBProgramVerifier;
import il.ac.bgu.cs.bp.bpjs.analysis.ExecutionTraceInspection;
import il.ac.bgu.cs.bp.bpjs.analysis.VerificationResult;
import il.ac.bgu.cs.bp.bpjs.analysis.violations.DetectedSafetyViolation;
import il.ac.bgu.cs.bp.bpjs.analysis.violations.JsErrorViolation;
import il.ac.bgu.cs.bp.bpjs.bprogramio.BProgramSyncSnapshotCloner;
import il.ac.bgu.cs.bp.bpjs.exceptions.BPjsRuntimeException;
import il.ac.bgu.cs.bp.bpjs.execution.BProgramRunner;
import il.ac.bgu.cs.bp.bpjs.execution.jsproxy.MapProxy;
import il.ac.bgu.cs.bp.bpjs.execution.listeners.BProgramRunnerListenerAdapter;
import il.ac.bgu.cs.bp.bpjs.execution.listeners.InMemoryEventLoggingListener;
import il.ac.bgu.cs.bp.bpjs.execution.tasks.FailedAssertionException;
import java.io.Serializable;
import java.util.ArrayList;
import java.util.Iterator;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.concurrent.ExecutorService;
import java.util.function.BiConsumer;
import java.util.function.Consumer;
import org.junit.Test;
import org.mozilla.javascript.Context;
import org.mozilla.javascript.Function;
import org.mozilla.javascript.Scriptable;

import static il.ac.bgu.cs.bp.bpjs.TestUtils.traceEventNames;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNotEquals;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertThrows;
import static org.junit.Assert.assertTrue;

/**
 * Tests the event step of {@link StorageModificationStrategy} that gets the b-threads.
 */
public class StrategyEventStepTest {

    /**
     * {@code main} requests {@code go} and then an event named after the store.
     * {@code victim} waits for {@code go}, and has an interrupt handler.
     */
    private static final String VICTIM =
        "bp.registerBThread('main', function () {" +
        "  bp.sync({request: bp.Event('go')});" +
        "  bp.sync({request: bp.Event('saw ' + bp.store.get('last'))});" +
        "});" +
        "bp.registerBThread('victim', function () {" +
        "  bp.setInterruptHandler(function (e) { handled.add(e.name); });" +
        "  bp.sync({waitFor: bp.Event('go')});" +
        "  bp.sync({request: bp.Event('victim resumed')});" +
        "});";

    /** {@code main} requests {@code go} and then {@code after}. */
    private static final String MAIN =
        "bp.registerBThread('main', function () {" +
        "  bp.sync({request: bp.Event('go')});" +
        "  bp.sync({request: bp.Event('after')});" +
        "});";

    @Test
    public void removedBThreadIsNotResumed_run() {
        Recorder handled = new Recorder();
        BProgram sut = victimProgram(handled, removeVictim(false));
        BProgramRunner rnr = new BProgramRunner(sut);
        var events = rnr.addListener(new InMemoryEventLoggingListener());
        List<String> removed = recordRemovals(rnr);
        rnr.run();

        assertEquals(List.of("go", "saw null"), events.eventNames());
        assertEquals(List.of("victim"), removed);
        assertEquals("go;", handled.names());
    }

    @Test
    public void removedBThreadIsNotResumed_dfs() throws Exception {
        Recorder handled = new Recorder();
        BProgram sut = victimProgram(handled, removeVictim(false));

        verifySingleTrace(sut, List.of("go", "saw null"));
        assertEquals("go;", handled.names());
    }

    @Test
    public void removalAndModificationInOneStep_run() {
        BProgram sut = victimProgram(new Recorder(), removeVictim(true));
        BProgramRunner rnr = new BProgramRunner(sut);
        var events = rnr.addListener(new InMemoryEventLoggingListener());
        rnr.run();

        assertEquals(List.of("go", "saw go"), events.eventNames());
    }

    @Test
    public void removalAndModificationInOneStep_dfs() throws Exception {
        verifySingleTrace(victimProgram(new Recorder(), removeVictim(true)), List.of("go", "saw go"));
    }

    @Test
    public void everyRemovalMethodInterrupts() {
        Map<String, BiConsumer<Set<BThreadSyncSnapshot>, BThreadSyncSnapshot>> ways = Map.of(
            "remove", (set, bt) -> assertTrue(set.remove(bt)),
            "removeIf", (set, bt) -> assertTrue(set.removeIf(x -> x == bt)),
            "iterator", (set, bt) -> {
                for (Iterator<BThreadSyncSnapshot> it = set.iterator(); it.hasNext();) {
                    if (it.next() == bt) it.remove();
                }
            },
            "removeAll", (set, bt) -> assertTrue(set.removeAll(List.of(bt))),
            "retainAll", (set, bt) -> assertTrue(set.retainAll(
                set.stream().filter(x -> x != bt).collect(java.util.stream.Collectors.toList()))));

        ways.forEach((name, way) -> assertVictimRemoved(name, (set, bt) -> way.accept(set, bt)));
    }

    /** The hash of a b-thread changes with its data, after it entered the set. */
    @Test
    public void bThreadWithChangedHashCanBeRemoved() {
        assertVictimRemoved("remove", (set, bt) -> {
            bt.setData("changed");
            assertTrue(set.remove(bt));
        });
        assertVictimRemoved("removeAll", (set, bt) -> {
            Set<BThreadSyncSnapshot> targets = new java.util.HashSet<>(List.of(bt));
            bt.setData("changed");
            assertTrue(set.removeAll(targets));
        });
        assertVictimRemoved("removeIf", (set, bt) -> {
            bt.setData("changed");
            assertTrue(set.removeIf(x -> x == bt));
        });
    }

    @Test
    public void clearInterruptsAllBThreads() {
        Recorder handled = new Recorder();
        BProgram sut = victimProgram(handled, onEvent("go", (bpss, set) -> set.clear()));
        BProgramRunner rnr = new BProgramRunner(sut);
        var events = rnr.addListener(new InMemoryEventLoggingListener());
        List<String> removed = recordRemovals(rnr);
        rnr.run();

        assertEquals(List.of("go"), events.eventNames());
        assertEquals(Set.of("main", "victim"), Set.copyOf(removed));
        assertEquals(2, removed.size());
        assertEquals("go;", handled.names());
    }

    /** A removal can be made by JavaScript the step runs. */
    @Test
    public void javaScriptCanRemoveBThreads_run() {
        Recorder handled = new Recorder();
        BProgram sut = victimProgram(handled, removeFromJavaScript());
        assertEquals(List.of("go", "saw null"), runEvents(sut));
        assertEquals("go;", handled.names());
    }

    @Test
    public void javaScriptCanRemoveBThreads_dfs() throws Exception {
        Recorder handled = new Recorder();
        verifySingleTrace(victimProgram(handled, removeFromJavaScript()), List.of("go", "saw null"));
        assertEquals("go;", handled.names());
    }

    /** A b-thread that the step removes and the event also interrupts is handled once. */
    @Test
    public void removedAndInterruptedBThreadIsHandledOnce_run() {
        Recorder handled = new Recorder();
        BProgramRunner rnr = new BProgramRunner(interruptedVictimProgram(handled));
        List<String> removed = recordRemovals(rnr);
        rnr.run();

        assertEquals(List.of("victim"), removed);
        assertEquals("go;", handled.names());
    }

    @Test
    public void removedAndInterruptedBThreadIsHandledOnce_dfs() throws Exception {
        Recorder handled = new Recorder();
        verifySingleTrace(interruptedVictimProgram(handled), List.of("go", "after"));
        assertEquals("go;", handled.names());
    }

    @Test
    public void addingBThreadsIsNotSupported() {
        List<Class<?>> thrown = new ArrayList<>();
        BProgram sut = new StringBProgram(MAIN);
        sut.setStorageModificationStrategy(onEvent("go", (bpss, set) -> {
            BThreadSyncSnapshot bt = set.iterator().next();
            thrown.add(assertThrows(UnsupportedOperationException.class, () -> set.add(bt)).getClass());
            thrown.add(assertThrows(UnsupportedOperationException.class, () -> set.addAll(List.of(bt))).getClass());
        }));
        new BProgramRunner(sut).run();

        assertEquals(2, thrown.size());
    }

    @Test
    public void stepRunsInRhinoContext() throws Exception {
        List<Context> contexts = new ArrayList<>();
        StorageModificationStrategy sms = onEvent("go", (bpss, set) -> contexts.add(Context.getCurrentContext()));
        withStartState(new StringBProgram(MAIN), sms, (start, exSvc) -> {
            assertNull(Context.getCurrentContext());
            start.triggerEvent(new BEvent("go"), exSvc, List.of(), sms);
            assertNull(Context.getCurrentContext());
        });

        assertEquals(1, contexts.size());
        assertNotNull(contexts.get(0));
    }

    private static final String LATE =
        "function lateBody() { bp.sync({request: bp.Event('late saw ' + bp.store.get('last'))}); }" +
        "function registerLate() { bp.registerBThread('late', lateBody); }" +
        "bp.registerBThread('main', function () { bp.sync({request: bp.Event('go')}); });";

    @Test
    public void bThreadRegisteredFromJavaStartsInTheStep_run() {
        assertEquals(List.of("go", "late saw go"), runEvents(lateProgram(true)));
    }

    @Test
    public void bThreadRegisteredFromJavaStartsInTheStep_dfs() throws Exception {
        verifySingleTrace(lateProgram(true), List.of("go", "late saw go"));
    }

    @Test
    public void bThreadRegisteredFromJavaScriptStartsInTheStep_run() {
        assertEquals(List.of("go", "late saw go"), runEvents(lateProgram(false)));
    }

    @Test
    public void bThreadRegisteredFromJavaScriptStartsInTheStep_dfs() throws Exception {
        verifySingleTrace(lateProgram(false), List.of("go", "late saw go"));
    }

    @Test
    public void removedBThreadIsReportedAsRemovedAndNotAsDone() {
        BProgram sut = new StringBProgram(
            "function lateBody() { bp.sync({request: bp.Event('late')}); }" +
            "bp.registerBThread('main', function () { bp.sync({request: bp.Event('go')}); });" +
            "bp.registerBThread('victim', function () { bp.sync({waitFor: bp.Event('go')}); });");
        sut.setStorageModificationStrategy(onEvent("go", (bpss, set) -> {
            set.removeIf(bt -> bt.getName().equals("victim"));
            register(bpss, "late", "lateBody");
        }));
        BProgramRunner rnr = new BProgramRunner(sut);
        List<String> removed = recordRemovals(rnr);
        List<String> done = new ArrayList<>();
        rnr.addListener(new BProgramRunnerListenerAdapter() {
            @Override
            public void bthreadDone(BProgram bp, BThreadSyncSnapshot theBThread) {
                done.add(theBThread.getName());
            }
        });
        rnr.run();

        assertEquals(List.of("victim"), removed);
        assertEquals(List.of("main", "late"), done);
    }

    @Test
    public void failedAssertionFromJava_run() {
        assertFailedAssertionInRun(onEvent("go", (bpss, set) -> {
            throw new FailedAssertionException("boom");
        }), false);
    }

    @Test
    public void failedAssertionFromJava_dfs() throws Exception {
        assertFailedAssertionInDfs(onEvent("go", (bpss, set) -> {
            throw new FailedAssertionException("boom");
        }), false);
    }

    @Test
    public void failedAssertionFromJavaScript_run() {
        assertFailedAssertionInRun(onEvent("go", (bpss, set) -> call(bpss, "failIt")), true);
    }

    @Test
    public void failedAssertionFromJavaScript_dfs() throws Exception {
        assertFailedAssertionInDfs(onEvent("go", (bpss, set) -> call(bpss, "failIt")), true);
    }

    private static final String FAILING =
        MAIN +
        "function failIt() { bp.ASSERT(false, 'boom'); }" +
        "function breakIt() { var o = null; o.x(); }" +
        "function badSet() { bp.EventSet('s', 5); }" +
        "function useStore() { bp.store.get('a'); }";

    @Test
    public void javaScriptError_run() {
        Exception error = runError(onEvent("go", (bpss, set) -> call(bpss, "breakIt")));
        assertTrue(error.getMessage(), error.getMessage().startsWith("JavaScript Error: "));
    }

    @Test
    public void javaScriptError_dfs() throws Exception {
        JsErrorViolation violation = verifyError(onEvent("go", (bpss, set) -> call(bpss, "breakIt")));
        assertTrue(violation.describe(), violation.getThrownException().getMessage().startsWith("JavaScript Error: "));
    }

    /** A BPjs exception thrown in JavaScript the step runs is thrown as is. */
    @Test
    public void bpjsExceptionFromJavaScript_run() {
        Exception error = runError(onEvent("go", (bpss, set) -> call(bpss, "badSet")));
        assertEquals("An event set predicate has to be a function.", error.getMessage());
    }

    @Test
    public void bpjsExceptionFromJava_run() {
        BPjsRuntimeException thrown = new BPjsRuntimeException("broken");
        assertTrue(thrown == runError(onEvent("go", (bpss, set) -> {
            throw thrown;
        })));
    }

    @Test
    public void storeIsNotAccessibleInTheStep_run() {
        Exception error = runError(onEvent("go", (bpss, set) -> call(bpss, "useStore")));
        assertStoreRefusal(error);
    }

    @Test
    public void storeIsNotAccessibleInTheStep_dfs() throws Exception {
        assertStoreRefusal(verifyError(onEvent("go", (bpss, set) -> call(bpss, "useStore"))).getThrownException());
    }

    @Test
    public void storeIsAccessibleAfterTheStep() throws Exception {
        StorageModificationStrategy sms = onEvent("go", (bpss, set) ->
            assertThrows(RuntimeException.class, () -> call(bpss, "useStore")));
        withStartState(new StringBProgram(FAILING), sms, (start, exSvc) -> {
            BProgramSyncSnapshot next = start.triggerEvent(new BEvent("go"), exSvc, List.of(), sms);
            try (Context cx = BPjs.enterRhinoContext()) {
                call(next, "useStore");
            }
        });
    }

    /**
     * {@code main} requests {@code go}, {@code next}, and then an event named after the store.
     * The interrupt handler of {@code victim} copies {@code last} to {@code copy}.
     */
    private static final String HANDLER_USES_STORE =
        "bp.registerBThread('main', function () {" +
        "  bp.sync({request: bp.Event('go')});" +
        "  bp.sync({request: bp.Event('next')});" +
        "  bp.sync({request: bp.Event('copied ' + bp.store.get('copy'))});" +
        "});" +
        "bp.registerBThread('victim', function () {" +
        "  bp.setInterruptHandler(function (e) {" +
        "    handled.add(e.name + ' ' + bp.store.get('last'));" +
        "    bp.store.put('copy', bp.store.get('last'));" +
        "  });" +
        "  bp.sync({waitFor: bp.Event('x')});" +
        "});";

    @Test
    public void handlerOfRemovedBThreadReadsTheStepsModifications_run() {
        Recorder handled = new Recorder();
        runEvents(handlerProgram(handled));
        assertEquals("go go;", handled.names());
    }

    @Test
    public void handlerOfRemovedBThreadReadsTheStepsModifications_dfs() throws Exception {
        Recorder handled = new Recorder();
        verifySingleTrace(handlerProgram(handled), List.of("go", "next", "copied go"));
        assertEquals("go go;", handled.names());
    }

    @Test
    public void handlerChangesAreReadAfterTheNextSync_run() {
        assertEquals(List.of("go", "next", "copied go"), runEvents(handlerProgram(new Recorder())));
    }

    @Test
    public void handlerChangesAreReadAfterTheNextSync_dfs() throws Exception {
        verifySingleTrace(handlerProgram(new Recorder()), List.of("go", "next", "copied go"));
    }

    @Test
    public void bThreadsAreNotEndedWhenTheStepFailsAnAssertion_run() {
        Recorder handled = new Recorder();
        BProgram sut = victimProgram(handled, removeAndFail());
        BProgramRunner rnr = new BProgramRunner(sut);
        List<String> removed = recordRemovals(rnr);
        rnr.run();

        assertEquals(List.of(), removed);
        assertEquals("", handled.names());
    }

    @Test
    public void bThreadsAreNotEndedWhenTheStepFailsAnAssertion_dfs() throws Exception {
        Recorder handled = new Recorder();
        VerificationResult res = new DfsBProgramVerifier().verify(victimProgram(handled, removeAndFail()));

        assertTrue(res.isViolationFound());
        assertEquals("", handled.names());
    }

    /** Another b-program run by the step uses its store, and the outer one stays closed afterwards. */
    @Test
    public void nestedProgramUsesItsStore_run() {
        List<Object> inner = new ArrayList<>();
        Exception error = runError(onEvent("go", (bpss, set) -> {
            inner.add(runNested());
            call(bpss, "useStore");
        }));

        assertEquals(List.of(List.of("a", "b 1")), inner);
        assertStoreRefusal(error);
    }

    @Test
    public void nestedProgramUsesItsStore_dfs() throws Exception {
        List<Object> inner = new ArrayList<>();
        JsErrorViolation violation = verifyError(onEvent("go", (bpss, set) -> {
            inner.add(runNested());
            call(bpss, "useStore");
        }));

        assertEquals(List.of(List.of("a", "b 1")), inner);
        assertStoreRefusal(violation.getThrownException());
    }

    /**
     * {@code driver} requests {@code start} and {@code stop} in turns. The step
     * registers {@code worker} on {@code start} and removes it on {@code stop},
     * and stores whether it is on. {@code worker} requests {@code work} once.
     * <p>
     * States (position of driver, worker, store):
     * <pre>
     *   S0: at start, none,    {}
     *   S1: at stop,  at work, {on: true}
     *   S2: at stop,  waiting, {on: true}
     *   S3: at start, none,    {on: false}
     * </pre>
     * Edges: S0-start-S1, S1-work-S2, S1-stop-S3, S2-stop-S3, S3-start-S1.
     * So there are 4 states and 5 edges.
     */
    @Test
    public void soundness_dfs() throws Exception {
        BProgram sut = new StringBProgram(
            "function workerBody() {" +
            "  bp.sync({request: bp.Event('work')});" +
            "  bp.sync({waitFor: bp.Event('never')});" +
            "}" +
            "bp.registerBThread('driver', function () {" +
            "  while (true) {" +
            "    bp.sync({request: bp.Event('start')});" +
            "    bp.sync({request: bp.Event('stop')});" +
            "  }" +
            "});");
        sut.setStorageModificationStrategy(new StorageModificationStrategy() {
            @Override
            public StorageConsolidationResult.Success eventSelected(BEvent event, BProgramSyncSnapshot bpss, Set<BThreadSyncSnapshot> bthreads) {
                if (event.getName().equals("start")) {
                    register(bpss, "worker", "workerBody");
                    return put("on", true);
                }
                if (event.getName().equals("stop")) {
                    bthreads.removeIf(bt -> bt.getName().equals("worker"));
                    return put("on", false);
                }
                return put(null, null);
            }
        });
        VerificationResult res = new DfsBProgramVerifier().verify(sut);

        assertTrue(!res.isViolationFound());
        assertEquals(4, res.getScannedStatesCount());
        assertEquals(5, res.getScannedEdgesCount());
    }

    @Test
    public void removalIsPartOfTheState() throws Exception {
        BProgram sut = new StringBProgram(MAIN
            + "bp.registerBThread('victim', function () { bp.sync({waitFor: bp.Event('x')}); });");
        StorageModificationStrategy keep = StorageModificationStrategy.PASSTHROUGH;
        StorageModificationStrategy remove = removeVictim(false);
        withStartState(sut, keep, (start, exSvc) -> {
            BEvent go = new BEvent("go");
            BProgramSyncSnapshot kept = BProgramSyncSnapshotCloner.clone(start).triggerEvent(go, exSvc, List.of(), keep);
            BProgramSyncSnapshot removed = BProgramSyncSnapshotCloner.clone(start).triggerEvent(go, exSvc, List.of(), remove);
            BProgramSyncSnapshot removedAgain = BProgramSyncSnapshotCloner.clone(start).triggerEvent(go, exSvc, List.of(), remove);

            assertNotEquals(kept, removed);
            assertEquals(removed, removedAgain);
            assertEquals(removed.hashCode(), removedAgain.hashCode());
        });
    }

    /** A removal updates the hash code of the triggered snapshot, also if it was computed before. */
    @Test
    public void removalUpdatesTheHashCode() throws Exception {
        for (boolean modify : new boolean[]{false, true}) {
            StorageModificationStrategy sms = removeVictim(modify);
            withStartState(victimProgram(new Recorder(), sms), sms, (start, exSvc) -> {
                int before = start.hashCode();
                start.triggerEvent(new BEvent("go"), exSvc, List.of(), sms);

                assertNotEquals(before, start.hashCode());
                assertEquals(start.copyWith(start.getExternalEvents()).hashCode(), start.hashCode());
            });
        }
    }

    @Test
    public void twoParameterStepCannotUseTheStore_run() {
        assertStoreRefusal(runError(onEventOnly("go", bpss -> call(bpss, "useStore"))));
    }

    @Test
    public void twoParameterStepFailedAssertion_run() {
        assertFailedAssertionInRun(onEventOnly("go", bpss -> {
            throw new FailedAssertionException("boom");
        }), false);
    }

    @Test
    public void twoParameterStepFailedAssertion_dfs() throws Exception {
        assertFailedAssertionInDfs(onEventOnly("go", bpss -> {
            throw new FailedAssertionException("boom");
        }), false);
    }

    @Test
    public void twoParameterStepJavaScriptError_run() {
        Exception error = runError(onEventOnly("go", bpss -> call(bpss, "breakIt")));
        assertTrue(error.getMessage(), error.getMessage().startsWith("JavaScript Error: "));
    }

    @Test
    public void twoParameterStepJavaScriptError_dfs() throws Exception {
        JsErrorViolation violation = verifyError(onEventOnly("go", bpss -> call(bpss, "breakIt")));
        assertTrue(violation.describe(), violation.getThrownException().getMessage().startsWith("JavaScript Error: "));
    }

    /** The triggered snapshot's hash code is right also if the step's b-threads do not reach their sync. */
    @Test
    public void removalUpdatesTheHashCodeWhenABThreadThrows() throws Exception {
        BProgram sut = new StringBProgram(
            "bp.registerBThread('main', function () {" +
            "  bp.sync({request: bp.Event('go')});" +
            "  bp.EventSet('s', 5);" +
            "});" +
            "bp.registerBThread('victim', function () { bp.sync({waitFor: bp.Event('x')}); });");
        StorageModificationStrategy sms = removeVictim(true);
        withStartState(sut, sms, (start, exSvc) -> {
            int before = start.hashCode();
            assertThrows(BPjsRuntimeException.class,
                () -> start.triggerEvent(new BEvent("go"), exSvc, List.of(), sms));

            assertNotEquals(before, start.hashCode());
            assertEquals(start.copyWith(start.getExternalEvents()).hashCode(), start.hashCode());
        });
    }

    /** A strategy sees the right hash code after a removal, while the next state is built. */
    @Test
    public void removalUpdatesTheHashCodeSeenByTheStrategy() throws Exception {
        List<Integer> cached = new ArrayList<>();
        List<Integer> fresh = new ArrayList<>();
        StorageModificationStrategy sms = new StorageModificationStrategy() {
            @Override
            public StorageConsolidationResult.Success eventSelected(BEvent event, BProgramSyncSnapshot bpss, Set<BThreadSyncSnapshot> bthreads) {
                bthreads.removeIf(bt -> bt.getName().equals("victim"));
                return put(null, null);
            }

            @Override
            public StorageConsolidationResult.Success incomingModifications(StorageConsolidationResult.Success modifications,
                    BProgramSyncSnapshot bpss, Set<BThreadSyncSnapshot> nextRoundBThreads) {
                cached.add(bpss.hashCode());
                fresh.add(bpss.copyWith(bpss.getExternalEvents()).hashCode());
                return modifications;
            }
        };
        withStartState(victimProgram(new Recorder(), sms), sms, (start, exSvc) -> {
            cached.clear();
            fresh.clear();
            start.hashCode();
            start.triggerEvent(new BEvent("go"), exSvc, List.of(), sms);
        });

        assertEquals(1, cached.size());
        assertEquals(fresh, cached);
    }

    /** A JavaScript error of a removed b-thread's handler is reported, and the run goes on. */
    @Test
    public void javaScriptErrorInHandlerOfRemovedBThread_run() {
        BProgram sut = new StringBProgram(FAILING_HANDLER);
        sut.setStorageModificationStrategy(removeVictim(false));
        BProgramRunner rnr = new BProgramRunner(sut);
        var events = rnr.addListener(new InMemoryEventLoggingListener());
        List<Exception> errors = recordErrors(rnr);
        rnr.run();

        assertEquals(List.of("go", "after"), events.eventNames());
        assertEquals(1, errors.size());
        assertTrue(errors.get(0).getMessage(), errors.get(0).getMessage().startsWith("JavaScript Error: "));
    }

    @Test
    public void javaScriptErrorInHandlerOfRemovedBThread_dfs() throws Exception {
        BProgram sut = new StringBProgram(FAILING_HANDLER);
        sut.setStorageModificationStrategy(removeVictim(false));
        VerificationResult res = new DfsBProgramVerifier().verify(sut);

        assertTrue(res.isViolationFound());
        String message = ((JsErrorViolation) res.getViolation().get()).getThrownException().getMessage();
        assertTrue(message, message.startsWith("JavaScript Error: "));
    }

    private static final String FAILING_HANDLER =
        MAIN +
        "bp.registerBThread('victim', function () {" +
        "  bp.setInterruptHandler(function (e) { var o = null; o.x(); });" +
        "  bp.sync({waitFor: bp.Event('x')});" +
        "});";

    /////////////////////////
    // Utilities

    /**
     * Records the calls of interrupt handlers. Verification copies the global
     * scope's objects with the states, so the calls are kept in a static field.
     */
    public static class Recorder implements Serializable {
        private static final StringBuilder NAMES = new StringBuilder();

        Recorder() {
            NAMES.setLength(0);
        }

        public void add(String name) {
            NAMES.append(name).append(';');
        }

        String names() {
            return NAMES.toString();
        }
    }

    private interface Step {
        void run(BProgramSyncSnapshot bpss, Set<BThreadSyncSnapshot> bthreads);
    }

    private interface StartStateTest {
        void run(BProgramSyncSnapshot start, ExecutorService exSvc) throws Exception;
    }

    private static void withStartState(BProgram bprog, StorageModificationStrategy sms, StartStateTest test) throws Exception {
        ExecutorService exSvc = BPjs.getExecutorServiceMaker().borrowWithName("StrategyEventStepTest");
        try {
            test.run(bprog.setup().start(exSvc, sms), exSvc);
        } finally {
            BPjs.getExecutorServiceMaker().returnService(exSvc);
        }
    }

    /** A strategy that runs {@code step} when {@code eventName} is selected, and changes nothing else. */
    private static StorageModificationStrategy onEvent(String eventName, Step step) {
        return new StorageModificationStrategy() {
            @Override
            public StorageConsolidationResult.Success eventSelected(BEvent event, BProgramSyncSnapshot bpss, Set<BThreadSyncSnapshot> bthreads) {
                if (event.getName().equals(eventName)) {
                    step.run(bpss, bthreads);
                }
                return put(null, null);
            }
        };
    }

    /** A strategy with only the two-parameter form, that runs {@code step} when {@code eventName} is selected. */
    private static StorageModificationStrategy onEventOnly(String eventName, Consumer<BProgramSyncSnapshot> step) {
        return new StorageModificationStrategy() {
            @Override
            public StorageConsolidationResult.Success eventSelected(BEvent event, BProgramSyncSnapshot bpss) {
                if (event.getName().equals(eventName)) {
                    step.accept(bpss);
                }
                return put(null, null);
            }
        };
    }

    /** Removes {@code victim} on {@code go}, and optionally stores the event name under {@code last}. */
    private static StorageModificationStrategy removeVictim(boolean modify) {
        return new StorageModificationStrategy() {
            @Override
            public StorageConsolidationResult.Success eventSelected(BEvent event, BProgramSyncSnapshot bpss, Set<BThreadSyncSnapshot> bthreads) {
                if (event.getName().equals("go")) {
                    bthreads.removeIf(bt -> bt.getName().equals("victim"));
                    if (modify) return put("last", "go");
                }
                return put(null, null);
            }
        };
    }

    /** Removes {@code victim} on {@code go}, by a JavaScript function that gets the set. */
    private static StorageModificationStrategy removeFromJavaScript() {
        return onEvent("go", (bpss, set) -> {
            Context cx = Context.getCurrentContext();
            Scriptable scope = bpss.getBProgram().getGlobalScope();
            Function remove = (Function) cx.evaluateString(scope,
                "(function (set) { set.removeIf(function (bt) { return bt.getName() == 'victim'; }); })",
                "remove", 1, null);
            remove.call(cx, scope, scope, new Object[]{Context.javaToJS(set, scope)});
        });
    }

    private static BProgram interruptedVictimProgram(Recorder handled) {
        BProgram sut = new StringBProgram(MAIN
            + "bp.registerBThread('victim', function () {"
            + "  bp.setInterruptHandler(function (e) { handled.add(e.name); });"
            + "  bp.sync({waitFor: bp.Event('x'), interrupt: bp.Event('go')});"
            + "});");
        sut.putInGlobalScope("handled", handled);
        sut.setStorageModificationStrategy(removeVictim(false));
        return sut;
    }

    private static BProgram handlerProgram(Recorder handled) {
        BProgram sut = new StringBProgram(HANDLER_USES_STORE);
        sut.putInGlobalScope("handled", handled);
        sut.setStorageModificationStrategy(removeVictim(true));
        return sut;
    }

    private static StorageModificationStrategy removeAndFail() {
        return onEvent("go", (bpss, set) -> {
            set.removeIf(bt -> bt.getName().equals("victim"));
            throw new FailedAssertionException("boom");
        });
    }

    private static StorageConsolidationResult.Success put(String key, Object value) {
        return new StorageConsolidationResult.Success(
            key == null ? Map.of() : Map.of(key, new MapProxy.PutValue<>(value)));
    }

    private static BProgram victimProgram(Recorder handled, StorageModificationStrategy sms) {
        BProgram sut = new StringBProgram(VICTIM);
        sut.putInGlobalScope("handled", handled);
        sut.setStorageModificationStrategy(sms);
        return sut;
    }

    private static void assertVictimRemoved(String way, BiConsumer<Set<BThreadSyncSnapshot>, BThreadSyncSnapshot> removal) {
        Recorder handled = new Recorder();
        BProgram sut = victimProgram(handled, onEvent("go", (bpss, set) -> {
            BThreadSyncSnapshot victim = set.stream().filter(bt -> bt.getName().equals("victim")).findAny().get();
            removal.accept(set, victim);
            assertEquals(way, 1, set.size());
        }));
        BProgramRunner rnr = new BProgramRunner(sut);
        var events = rnr.addListener(new InMemoryEventLoggingListener());
        List<String> removed = recordRemovals(rnr);
        rnr.run();

        assertEquals(way, List.of("go", "saw null"), events.eventNames());
        assertEquals(way, List.of("victim"), removed);
        assertEquals(way, "go;", handled.names());
    }

    private static BProgram lateProgram(boolean fromJava) {
        BProgram sut = new StringBProgram(LATE);
        sut.setStorageModificationStrategy(new StorageModificationStrategy() {
            @Override
            public StorageConsolidationResult.Success eventSelected(BEvent event, BProgramSyncSnapshot bpss, Set<BThreadSyncSnapshot> bthreads) {
                if (!event.getName().equals("go")) return put(null, null);
                if (fromJava) {
                    register(bpss, "late", "lateBody");
                } else {
                    call(bpss, "registerLate");
                }
                return put("last", "go");
            }
        });
        return sut;
    }

    private static Function function(BProgramSyncSnapshot bpss, String name) {
        Scriptable scope = bpss.getBProgram().getGlobalScope();
        return (Function) scope.get(name, scope);
    }

    private static void register(BProgramSyncSnapshot bpss, String name, String functionName) {
        bpss.getBProgram().registerBThread(new BThreadSyncSnapshot(name, function(bpss, functionName), bpss.getBProgram()));
    }

    /** Calls a function of the program's global scope. */
    private static void call(BProgramSyncSnapshot bpss, String name) {
        Scriptable scope = bpss.getBProgram().getGlobalScope();
        function(bpss, name).call(Context.getCurrentContext(), scope, scope, new Object[0]);
    }

    /** Runs a b-program that uses its store from its code, its b-thread, its step and a handler. */
    private static List<String> runNested() {
        BProgram inner = new StringBProgram(
            "bp.store.put('top', 1);" +
            "bp.registerBThread('victim', function () {" +
            "  bp.setInterruptHandler(function (e) { handled.add('top ' + bp.store.get('top')); });" +
            "  bp.sync({waitFor: bp.Event('never'), interrupt: bp.Event('a')});" +
            "});" +
            "bp.registerBThread('t', function () {" +
            "  bp.sync({request: bp.Event('a')});" +
            "  bp.sync({request: bp.Event('b ' + bp.store.get('top'))});" +
            "});");
        Recorder handled = new Recorder();
        inner.putInGlobalScope("handled", handled);
        inner.setStorageModificationStrategy(onEvent("a", (bpss, set) -> {}));
        List<String> events = runEvents(inner);
        assertEquals("top 1;", handled.names());
        return events;
    }

    private static List<String> runEvents(BProgram sut) {
        BProgramRunner rnr = new BProgramRunner(sut);
        var events = rnr.addListener(new InMemoryEventLoggingListener());
        List<Exception> errors = recordErrors(rnr);
        rnr.run();
        assertEquals(List.of(), errors);
        return events.eventNames();
    }

    private static List<String> recordRemovals(BProgramRunner rnr) {
        List<String> removed = new ArrayList<>();
        rnr.addListener(new BProgramRunnerListenerAdapter() {
            @Override
            public void bthreadRemoved(BProgram bp, BThreadSyncSnapshot theBThread) {
                removed.add(theBThread.getName());
            }
        });
        return removed;
    }

    private static List<Exception> recordErrors(BProgramRunner rnr) {
        List<Exception> errors = new ArrayList<>();
        rnr.addListener(new BProgramRunnerListenerAdapter() {
            @Override
            public void error(BProgram bp, Exception ex) {
                errors.add(ex);
            }
        });
        return errors;
    }

    /** Runs {@link #FAILING} with {@code sms}, and returns the single error. */
    private static Exception runError(StorageModificationStrategy sms) {
        BProgram sut = new StringBProgram(FAILING);
        sut.setStorageModificationStrategy(sms);
        BProgramRunner rnr = new BProgramRunner(sut);
        List<Exception> errors = recordErrors(rnr);
        rnr.run();
        assertEquals(1, errors.size());
        return errors.get(0);
    }

    private static JsErrorViolation verifyError(StorageModificationStrategy sms) throws Exception {
        BProgram sut = new StringBProgram(FAILING);
        sut.setStorageModificationStrategy(sms);
        VerificationResult res = new DfsBProgramVerifier().verify(sut);
        assertTrue(res.isViolationFound());
        return (JsErrorViolation) res.getViolation().get();
    }

    private static void assertStoreRefusal(Throwable error) {
        assertTrue(String.valueOf(error), error instanceof BPjsRuntimeException);
        assertTrue(error.getMessage(), error.getMessage().contains("modifications the step returns"));
    }

    private static void assertViolation(SafetyViolationTag tag, boolean fromJavaScript) {
        FailedAssertionViolation violation = (FailedAssertionViolation) tag;
        assertEquals("boom", violation.getMessage());
        assertEquals("---strategy_event_step", violation.getBThreadName());
        assertEquals(fromJavaScript, violation.getScriptStack() != null);
    }

    private static void assertFailedAssertionInRun(StorageModificationStrategy sms, boolean fromJavaScript) {
        BProgram sut = new StringBProgram(FAILING);
        sut.setStorageModificationStrategy(sms);
        BProgramRunner rnr = new BProgramRunner(sut);
        var events = rnr.addListener(new InMemoryEventLoggingListener());
        List<SafetyViolationTag> failures = new ArrayList<>();
        rnr.addListener(new BProgramRunnerListenerAdapter() {
            @Override
            public void assertionFailed(BProgram bp, SafetyViolationTag theFailedAssertion) {
                failures.add(theFailedAssertion);
            }
        });
        rnr.run();

        assertEquals(List.of("go"), events.eventNames());
        assertEquals(1, failures.size());
        assertViolation(failures.get(0), fromJavaScript);
    }

    private static void assertFailedAssertionInDfs(StorageModificationStrategy sms, boolean fromJavaScript) throws Exception {
        BProgram sut = new StringBProgram(FAILING);
        sut.setStorageModificationStrategy(sms);
        VerificationResult res = new DfsBProgramVerifier().verify(sut);

        assertTrue(res.isViolationFound());
        DetectedSafetyViolation violation = (DetectedSafetyViolation) res.getViolation().get();
        assertEquals(List.of("go"), traceEventNames(violation.getCounterExampleTrace()));
        assertTrue(violation.getCounterExampleTrace().getLastState().getDataStore().isEmpty());
        assertViolation(violation.getDetectedViolation(), fromJavaScript);
    }

    private static void verifySingleTrace(BProgram sut, List<String> expected) throws Exception {
        List<List<String>> ends = new ArrayList<>();
        DfsBProgramVerifier vfr = new DfsBProgramVerifier();
        vfr.addInspection(ExecutionTraceInspection.named("ended", t -> {
            if (t.getLastState().noBThreadsLeft()) {
                ends.add(traceEventNames(t));
            }
            return Optional.empty();
        }));
        VerificationResult res = vfr.verify(sut);

        assertTrue(!res.isViolationFound());
        assertEquals(List.of(expected), ends);
    }
}

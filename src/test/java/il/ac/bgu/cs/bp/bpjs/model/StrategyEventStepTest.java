package il.ac.bgu.cs.bp.bpjs.model;

import il.ac.bgu.cs.bp.bpjs.BPjs;
import il.ac.bgu.cs.bp.bpjs.analysis.DfsBProgramVerifier;
import il.ac.bgu.cs.bp.bpjs.analysis.ExecutionTraceInspection;
import il.ac.bgu.cs.bp.bpjs.analysis.VerificationResult;
import il.ac.bgu.cs.bp.bpjs.analysis.violations.DetectedSafetyViolation;
import il.ac.bgu.cs.bp.bpjs.analysis.violations.JsErrorViolation;
import il.ac.bgu.cs.bp.bpjs.analysis.violations.Violation;
import il.ac.bgu.cs.bp.bpjs.exceptions.BPjsRuntimeException;
import il.ac.bgu.cs.bp.bpjs.execution.BProgramRunner;
import il.ac.bgu.cs.bp.bpjs.execution.jsproxy.MapProxy;
import il.ac.bgu.cs.bp.bpjs.execution.listeners.BProgramRunnerListenerAdapter;
import il.ac.bgu.cs.bp.bpjs.execution.listeners.InMemoryEventLoggingListener;
import il.ac.bgu.cs.bp.bpjs.execution.tasks.FailedAssertionException;
import java.io.Serializable;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.ExecutorService;
import java.util.function.Consumer;
import org.junit.Test;
import org.mozilla.javascript.Context;
import org.mozilla.javascript.Function;
import org.mozilla.javascript.Scriptable;
import org.mozilla.javascript.ScriptableObject;

import static il.ac.bgu.cs.bp.bpjs.TestUtils.traceEventNames;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertThrows;
import static org.junit.Assert.assertTrue;

/**
 * Tests how the event step of {@link StorageModificationStrategy} runs: its
 * Rhino context, its errors, and {@code bp.store} during it.
 */
public class StrategyEventStepTest {

    /** {@code main} requests {@code go} and then {@code after}. */
    private static final String MAIN =
        "bp.registerBThread('main', function () {" +
        "  bp.sync({request: bp.Event('go')});" +
        "  bp.sync({request: bp.Event('after')});" +
        "});";

    @Test
    public void stepRunsInRhinoContext() throws Exception {
        List<Context> contexts = new ArrayList<>();
        StorageModificationStrategy sms = onEvent("go", bpss -> contexts.add(Context.getCurrentContext()));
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

    private static final String FAILING =
        MAIN +
        "function failIt() { bp.ASSERT(false, 'boom'); }" +
        "function breakIt() { var o = null; o.x(); }" +
        "function badSet() { bp.EventSet('s', 5); }" +
        "function useStore() { bp.store.get('a'); }";

    @Test
    public void javaScriptError_run() {
        Exception error = runError(onEvent("go", bpss -> call(bpss, "breakIt")));
        assertTrue(error.getMessage(), error.getMessage().startsWith("JavaScript Error: "));
    }

    @Test
    public void javaScriptError_dfs() throws Exception {
        JsErrorViolation violation = verifyError(onEvent("go", bpss -> call(bpss, "breakIt")));
        assertTrue(violation.describe(), violation.getThrownException().getMessage().startsWith("JavaScript Error: "));
    }

    /** A failed {@code bp.ASSERT} in the step is a failed assertion, as in a b-thread. */
    @Test
    public void failedAssertion_run() {
        assertStepAssertionFailsInRun(onEvent("go", bpss -> call(bpss, "failIt")));
    }

    @Test
    public void failedAssertion_dfs() throws Exception {
        assertStepAssertionFailsInDfs(onEvent("go", bpss -> call(bpss, "failIt")));
    }

    /** The same holds for a strategy that throws the exception of the assertion itself. */
    @Test
    public void failedAssertionThrownByTheStrategy_run() {
        assertStepAssertionFailsInRun(onEvent("go", bpss -> { throw new FailedAssertionException("boom"); }));
    }

    @Test
    public void failedAssertionThrownByTheStrategy_dfs() throws Exception {
        assertStepAssertionFailsInDfs(onEvent("go", bpss -> { throw new FailedAssertionException("boom"); }));
    }

    /** A BPjs exception thrown in JavaScript the step runs is thrown as is. */
    @Test
    public void bpjsExceptionFromJavaScript_run() {
        Exception error = runError(onEvent("go", bpss -> call(bpss, "badSet")));
        assertEquals("An event set predicate has to be a function.", error.getMessage());
    }

    @Test
    public void bpjsExceptionFromJava_run() {
        BPjsRuntimeException thrown = new BPjsRuntimeException("broken");
        assertTrue(thrown == runError(onEvent("go", bpss -> {
            throw thrown;
        })));
    }

    @Test
    public void storeIsNotAccessibleInTheStep_run() {
        Exception error = runError(onEvent("go", bpss -> call(bpss, "useStore")));
        assertStoreRefusal(error);
    }

    @Test
    public void storeIsNotAccessibleInTheStep_dfs() throws Exception {
        assertStoreRefusal(verifyError(onEvent("go", bpss -> call(bpss, "useStore"))).getThrownException());
    }

    @Test
    public void storeIsAccessibleAfterTheStep() throws Exception {
        StorageModificationStrategy sms = onEvent("go", bpss ->
            assertThrows(RuntimeException.class, () -> call(bpss, "useStore")));
        withStartState(new StringBProgram(FAILING), sms, (start, exSvc) -> {
            BProgramSyncSnapshot next = start.triggerEvent(new BEvent("go"), exSvc, List.of(), sms);
            try (Context cx = BPjs.enterRhinoContext()) {
                call(next, "useStore");
            }
        });
    }

    /** Another b-program run by the step uses its store, and the outer one stays closed afterwards. */
    @Test
    public void nestedProgramUsesItsStore_run() {
        List<Object> inner = new ArrayList<>();
        Exception error = runError(onEvent("go", bpss -> {
            inner.add(runNested());
            call(bpss, "useStore");
        }));

        assertEquals(List.of(List.of("a", "b 1")), inner);
        assertStoreRefusal(error);
    }

    @Test
    public void nestedProgramUsesItsStore_dfs() throws Exception {
        List<Object> inner = new ArrayList<>();
        JsErrorViolation violation = verifyError(onEvent("go", bpss -> {
            inner.add(runNested());
            call(bpss, "useStore");
        }));

        assertEquals(List.of(List.of("a", "b 1")), inner);
        assertStoreRefusal(violation.getThrownException());
    }

    /** The step changes {@code stats}, which {@code victim} holds in its request, and so its hash code. */
    private static final String CHANGED =
        "const stats = {n: 0};" +
        "function change() { stats.n++; }" +
        "const report = bp.EventSet('report', function (e) { return e.name == 'report'; });" +
        "bp.registerBThread('victim', function () {" +
        "  bp.sync({request: bp.Event('report', stats), interrupt: bp.Event('stop')});" +
        "  bp.sync({request: bp.Event('resumed')});" +
        "});" +
        "bp.registerBThread('env', function () {" +
        "  bp.sync({request: bp.Event('stop'), block: report});" +
        "  bp.sync({request: bp.Event('end'), block: report});" +
        "});";

    @Test
    public void interruptedBThreadEndsThoughTheStepChangedItsRequest_run() {
        assertEquals(List.of("stop", "end"), runEvents(changedProgram()));
    }

    @Test
    public void interruptedBThreadEndsThoughTheStepChangedItsRequest_dfs() throws Exception {
        // Verification copies b-threads, so the step changes the copy's request itself.
        BProgram sut = new StringBProgram(CHANGED);
        sut.setStorageModificationStrategy(onEvent("stop", bpss ->
            bpss.getBThreadSnapshots().stream()
                .filter(bt -> bt.getName().equals("victim"))
                .flatMap(bt -> bt.getSyncStatement().getRequest().stream())
                .forEach(e -> ScriptableObject.putProperty((Scriptable) e.getData(), "n", 1))));
        verifySingleTrace(sut, List.of("stop", "end"));
    }

    private static BProgram changedProgram() {
        BProgram sut = new StringBProgram(CHANGED);
        sut.setStorageModificationStrategy(onEvent("stop", bpss -> call(bpss, "change")));
        return sut;
    }

    /**
     * {@code main} requests {@code go}, {@code next}, and then an event named after the store.
     * {@code go} interrupts {@code victim}, whose handler copies {@code last} to {@code copy}.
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
        "  bp.sync({waitFor: bp.Event('x'), interrupt: bp.Event('go')});" +
        "});";

    @Test
    public void handlerReadsTheStepsModifications_run() {
        Recorder handled = new Recorder();
        runEvents(handlerProgram(handled));
        assertEquals("go go;", handled.names());
    }

    @Test
    public void handlerReadsTheStepsModifications_dfs() throws Exception {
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

    /** {@link #HANDLER_USES_STORE}, with a step that puts {@code last} when {@code go} is selected. */
    private static BProgram handlerProgram(Recorder handled) {
        BProgram sut = new StringBProgram(HANDLER_USES_STORE);
        sut.putInGlobalScope("handled", handled);
        sut.setStorageModificationStrategy(new StorageModificationStrategy() {
            @Override
            public StorageConsolidationResult.Success eventSelected(BEvent event, BProgramSyncSnapshot bpss) {
                return event.getName().equals("go") ? put("last", "go") : put(null, null);
            }
        });
        return sut;
    }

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
    private static StorageModificationStrategy onEvent(String eventName, Consumer<BProgramSyncSnapshot> step) {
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

    private static StorageConsolidationResult.Success put(String key, Object value) {
        return new StorageConsolidationResult.Success(
            key == null ? Map.of() : Map.of(key, new MapProxy.PutValue<>(value)));
    }

    private static BProgram lateProgram(boolean fromJava) {
        BProgram sut = new StringBProgram(LATE);
        sut.setStorageModificationStrategy(new StorageModificationStrategy() {
            @Override
            public StorageConsolidationResult.Success eventSelected(BEvent event, BProgramSyncSnapshot bpss) {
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
        inner.setStorageModificationStrategy(onEvent("a", bpss -> {}));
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

    /** Runs {@link #FAILING} with {@code sms}: the step of {@code go} fails an assertion, and no b-thread advances. */
    private static void assertStepAssertionFailsInRun(StorageModificationStrategy sms) {
        BProgram sut = new StringBProgram(FAILING);
        sut.setStorageModificationStrategy(sms);
        BProgramRunner rnr = new BProgramRunner(sut);
        var events = rnr.addListener(new InMemoryEventLoggingListener());
        List<Exception> errors = recordErrors(rnr);
        List<SafetyViolationTag> failed = new ArrayList<>();
        rnr.addListener(new BProgramRunnerListenerAdapter() {
            @Override
            public void assertionFailed(BProgram bp, SafetyViolationTag theFailedAssertion) {
                failed.add(theFailedAssertion);
            }
        });
        rnr.run();

        assertEquals(List.of(), errors);
        assertEquals(1, failed.size());
        assertStepAssertion(failed.get(0));
        assertEquals(List.of("go"), events.eventNames());
    }

    private static void assertStepAssertionFailsInDfs(StorageModificationStrategy sms) throws Exception {
        BProgram sut = new StringBProgram(FAILING);
        sut.setStorageModificationStrategy(sms);
        VerificationResult res = new DfsBProgramVerifier().verify(sut);

        assertTrue(res.isViolationFound());
        Violation violation = res.getViolation().get();
        assertTrue(violation.describe(), violation instanceof DetectedSafetyViolation);
        assertStepAssertion(((DetectedSafetyViolation) violation).getDetectedViolation());
        assertEquals(List.of("go"), traceEventNames(violation.getCounterExampleTrace()));
    }

    private static void assertStepAssertion(SafetyViolationTag tag) {
        assertTrue(String.valueOf(tag), tag instanceof FailedAssertionViolation);
        assertEquals("boom", tag.getMessage());
        assertEquals("---event_step", ((FailedAssertionViolation) tag).getBThreadName());
    }

    private static void assertStoreRefusal(Throwable error) {
        assertTrue(String.valueOf(error), error instanceof BPjsRuntimeException);
        assertTrue(error.getMessage(), error.getMessage().contains("modifications the step returns"));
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

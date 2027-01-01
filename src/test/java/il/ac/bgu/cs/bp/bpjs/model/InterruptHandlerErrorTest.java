package il.ac.bgu.cs.bp.bpjs.model;

import il.ac.bgu.cs.bp.bpjs.analysis.DfsBProgramVerifier;
import il.ac.bgu.cs.bp.bpjs.analysis.VerificationResult;
import il.ac.bgu.cs.bp.bpjs.analysis.violations.DetectedSafetyViolation;
import il.ac.bgu.cs.bp.bpjs.analysis.violations.JsErrorViolation;
import il.ac.bgu.cs.bp.bpjs.exceptions.BPjsRuntimeException;
import il.ac.bgu.cs.bp.bpjs.execution.BProgramRunner;
import il.ac.bgu.cs.bp.bpjs.execution.listeners.BProgramRunnerListenerAdapter;
import il.ac.bgu.cs.bp.bpjs.execution.listeners.InMemoryEventLoggingListener;
import java.util.ArrayList;
import java.util.List;
import org.junit.Test;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertTrue;

/**
 * Errors thrown by the interrupt handlers of b-threads an event interrupts.
 */
public class InterruptHandlerErrorTest {

    /** {@code victim} is interrupted by {@code go}, and its handler runs {@code handlerCode}. */
    private static BProgram program(String handlerCode) {
        return new StringBProgram(
            "bp.registerBThread('main', function () {" +
            "  bp.sync({request: bp.Event('go')});" +
            "  bp.sync({request: bp.Event('after')});" +
            "});" +
            "bp.registerBThread('victim', function () {" +
            "  bp.setInterruptHandler(function (e) { " + handlerCode + " });" +
            "  bp.sync({waitFor: bp.Event('x'), interrupt: bp.Event('go')});" +
            "});");
    }

    private static final String TYPE_ERROR = "var o = null; o.x();";
    private static final String THROW = "throw 'thrown by handler';";
    private static final String BPJS_ERROR = "bp.EventSet('s', 5);";
    private static final String JAVA_ERROR = "java.lang.Integer.parseInt('x');";
    private static final String FORK = "bp.fork();";
    private static final String ASSERT = "bp.ASSERT(false, 'handler assert');";

    @Test
    public void typeError_run() {
        assertReportedInRun(TYPE_ERROR, "JavaScript Error: TypeError");
    }

    @Test
    public void thrownValue_run() {
        assertReportedInRun(THROW, "thrown by handler");
    }

    @Test
    public void bpjsError_run() {
        assertReportedInRun(BPJS_ERROR, "An event set predicate has to be a function.");
    }

    @Test
    public void typeError_dfs() throws Exception {
        assertViolation(TYPE_ERROR, "JavaScript Error: TypeError");
    }

    @Test
    public void thrownValue_dfs() throws Exception {
        assertViolation(THROW, "thrown by handler");
    }

    @Test
    public void bpjsError_dfs() throws Exception {
        assertViolation(BPJS_ERROR, "An event set predicate has to be a function.");
    }

    @Test
    public void javaError_run() {
        assertReportedInRun(JAVA_ERROR, "NumberFormatException");
    }

    @Test
    public void javaError_dfs() throws Exception {
        assertViolation(JAVA_ERROR, "NumberFormatException");
    }

    /** A handler is not a b-thread, so it cannot fork. */
    @Test
    public void fork_run() {
        assertReportedInRun(FORK, "bp.fork");
    }

    @Test
    public void fork_dfs() throws Exception {
        assertViolation(FORK, "bp.fork");
    }

    /** A failed assertion in a handler fails the run, as one in a b-thread does. */
    @Test
    public void failedAssertion_run() {
        BProgramRunner rnr = new BProgramRunner(program(ASSERT));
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
        assertHandlerAssertion(failures.get(0));
    }

    @Test
    public void failedAssertion_dfs() throws Exception {
        VerificationResult res = new DfsBProgramVerifier().verify(program(ASSERT));

        assertTrue(res.isViolationFound());
        assertHandlerAssertion(((DetectedSafetyViolation) res.getViolation().get()).getDetectedViolation());
    }

    private static void assertHandlerAssertion(SafetyViolationTag tag) {
        FailedAssertionViolation failure = (FailedAssertionViolation) tag;
        assertEquals("handler assert", failure.getMessage());
        assertEquals("victim", failure.getBThreadName());
    }

    private static void assertReportedInRun(String handlerCode, String message) {
        BProgramRunner rnr = new BProgramRunner(program(handlerCode));
        var events = rnr.addListener(new InMemoryEventLoggingListener());
        List<Exception> errors = new ArrayList<>();
        rnr.addListener(new BProgramRunnerListenerAdapter() {
            @Override
            public void error(BProgram bp, Exception ex) {
                errors.add(ex);
            }
        });
        rnr.run();

        assertEquals(List.of("go", "after"), events.eventNames());
        assertEquals(1, errors.size());
        assertTrue(errors.get(0) instanceof BPjsRuntimeException);
        assertTrue(errors.get(0).getMessage(), errors.get(0).getMessage().contains(message));
    }

    private static void assertViolation(String handlerCode, String message) throws Exception {
        VerificationResult res = new DfsBProgramVerifier().verify(program(handlerCode));

        assertTrue(res.isViolationFound());
        String actual = ((JsErrorViolation) res.getViolation().get()).getThrownException().getMessage();
        assertTrue(actual, actual.contains(message));
    }
}

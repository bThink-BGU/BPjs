package il.ac.bgu.cs.bp.bpjs.model;

import il.ac.bgu.cs.bp.bpjs.analysis.DfsBProgramVerifier;
import il.ac.bgu.cs.bp.bpjs.analysis.VerificationResult;
import il.ac.bgu.cs.bp.bpjs.analysis.violations.DetectedSafetyViolation;
import il.ac.bgu.cs.bp.bpjs.analysis.violations.Violation;
import il.ac.bgu.cs.bp.bpjs.execution.BProgramRunner;
import il.ac.bgu.cs.bp.bpjs.execution.listeners.BProgramRunnerListenerAdapter;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import org.junit.Test;
import org.mozilla.javascript.Context;
import org.mozilla.javascript.Function;
import org.mozilla.javascript.Scriptable;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertTrue;

/**
 * A failed {@code bp.ASSERT} is a failed assertion wherever program code runs,
 * also when JavaScript catches it and throws it again.
 */
public class FailedAssertionPlacesTest {

    private static final String ASSERT = "bp.ASSERT(false, 'x');";
    private static final String RETHROW = "try { bp.ASSERT(false, 'x') } catch (e) { throw e }";

    /** {@code main} requests {@code go}. */
    private static final String MAIN = "bp.registerBThread('main', function () { bp.sync({request: bp.Event('go')}) });";

    @Test
    public void topLevelCode() throws Exception {
        assertFailedAssertion(ASSERT, "---init_code");
    }

    @Test
    public void topLevelCode_rethrown() throws Exception {
        assertFailedAssertion(RETHROW, "---init_code");
    }

    @Test
    public void bthreadStart_rethrown() throws Exception {
        assertFailedAssertion(bthread(RETHROW), "bt");
    }

    @Test
    public void bthreadAfterSync_rethrown() throws Exception {
        assertFailedAssertion(bthread("bp.sync({request: bp.Event('go')}); " + RETHROW), "bt");
    }

    /** JavaScript catches a Java exception as an Error that holds it. The exception itself can be thrown too. */
    @Test
    public void bthread_rethrownJavaException() throws Exception {
        assertFailedAssertion(bthread("try { bp.ASSERT(false, 'x') } catch (e) { throw e.javaException }"), "bt");
    }

    @Test
    public void interruptHandler_rethrown() throws Exception {
        assertFailedAssertion(MAIN + bthread(
            "bp.setInterruptHandler(function (evt) { " + RETHROW + " });" +
            "bp.sync({waitFor: bp.Event('never'), interrupt: bp.Event('go')});"), "bt");
    }

    @Test
    public void eventStep_rethrown() throws Exception {
        assertFailedAssertion(MAIN + "function failIt() { " + RETHROW + " }", "---event_step", true);
    }

    private static String bthread(String body) {
        return "bp.registerBThread('bt', function () { " + body + " });";
    }

    private static void assertFailedAssertion(String code, String name) throws Exception {
        assertFailedAssertion(code, name, false);
    }

    /**
     * Runs and verifies {@code code}: both end with the failed assertion {@code x} of {@code name}.
     * @param callFailIt whether the event step of {@code go} calls the program's {@code failIt}.
     */
    private static void assertFailedAssertion(String code, String name, boolean callFailIt) throws Exception {
        BProgramRunner rnr = new BProgramRunner(program(code, callFailIt));
        List<Exception> errors = new ArrayList<>();
        List<SafetyViolationTag> failed = new ArrayList<>();
        rnr.addListener(new BProgramRunnerListenerAdapter() {
            @Override
            public void error(BProgram bp, Exception ex) {
                errors.add(ex);
            }

            @Override
            public void assertionFailed(BProgram bp, SafetyViolationTag theFailedAssertion) {
                failed.add(theFailedAssertion);
            }
        });
        rnr.run();
        assertEquals(List.of(), errors);
        assertEquals(1, failed.size());
        assertTag(failed.get(0), name);

        VerificationResult res = new DfsBProgramVerifier().verify(program(code, callFailIt));
        assertTrue(res.isViolationFound());
        Violation violation = res.getViolation().get();
        assertTrue(violation.describe(), violation instanceof DetectedSafetyViolation);
        assertTag(((DetectedSafetyViolation) violation).getDetectedViolation(), name);
    }

    private static void assertTag(SafetyViolationTag tag, String name) {
        assertTrue(String.valueOf(tag), tag instanceof FailedAssertionViolation);
        assertEquals("x", tag.getMessage());
        assertEquals(name, ((FailedAssertionViolation) tag).getBThreadName());
    }

    private static BProgram program(String code, boolean callFailIt) {
        BProgram bprog = new StringBProgram(code);
        if (callFailIt) {
            bprog.setStorageModificationStrategy(new StorageModificationStrategy() {
                @Override
                public StorageConsolidationResult.Success eventSelected(BEvent event, BProgramSyncSnapshot bpss) {
                    Scriptable scope = bpss.getBProgram().getGlobalScope();
                    ((Function) scope.get("failIt", scope)).call(Context.getCurrentContext(), scope, scope, new Object[0]);
                    return new StorageConsolidationResult.Success(Map.of());
                }
            });
        }
        return bprog;
    }
}

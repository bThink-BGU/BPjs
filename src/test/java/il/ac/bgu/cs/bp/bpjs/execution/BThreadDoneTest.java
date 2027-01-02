package il.ac.bgu.cs.bp.bpjs.execution;

import il.ac.bgu.cs.bp.bpjs.execution.listeners.BProgramRunnerListenerAdapter;
import il.ac.bgu.cs.bp.bpjs.model.BProgram;
import il.ac.bgu.cs.bp.bpjs.model.BThreadSyncSnapshot;
import il.ac.bgu.cs.bp.bpjs.model.StringBProgram;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import static org.junit.Assert.assertEquals;
import org.junit.Test;

/**
 * Listeners are told, once, of each b-thread that ran to completion.
 */
public class BThreadDoneTest {

    @Test
    public void afterItsLastSync() {
        assertEquals( List.of("t"), doneBThreads(
            "bp.registerBThread('t', function () { bp.sync({request: bp.Event('a')}); });") );
    }

    @Test
    public void afterItsLastSync_withStoreChanges() {
        assertEquals( List.of("t"), doneBThreads(
            "bp.registerBThread('t', function () { bp.sync({request: bp.Event('a')}); bp.store.put('k', 1); });") );
    }

    @Test
    public void beforeItsFirstSync() {
        assertEquals( List.of("changes", "plain"), doneBThreads(
            "bp.registerBThread('plain', function () {});" +
            "bp.registerBThread('changes', function () { bp.store.put('k', 1); });") );
    }

    @Test
    public void addedByAnotherBThread() {
        assertEquals( List.of("child", "parent"), doneBThreads(
            "bp.registerBThread('parent', function () {" +
            "  bp.sync({request: bp.Event('a')});" +
            "  bp.registerBThread('child', function () { bp.store.put('k', 1); });" +
            "});") );
    }

    @Test
    public void forkedChild() {
        List<String> done = doneBThreads(
            "bp.registerBThread('parent', function () {" +
            "  if (bp.fork()) { bp.store.put('k', 1); return; }" +
            "  bp.sync({request: bp.Event('a')});" +
            "});");
        assertEquals( 2, done.size() );
        assertEquals( "parent", done.get(1) );
    }

    /** An interrupted b-thread is removed, and not done, also when its handler changes the store. */
    @Test
    public void notWhenInterrupted() {
        assertEquals( List.of("requester"), doneBThreads(
            "bp.registerBThread('interrupted', function () {" +
            "  bp.setInterruptHandler(function (e) { bp.store.put('k', 1); });" +
            "  bp.sync({interrupt: bp.Event('a')});" +
            "});" +
            "bp.registerBThread('requester', function () { bp.sync({request: bp.Event('a')}); });") );
    }

    /** A b-thread that fails an assertion did not run to completion. */
    @Test
    public void notWhenAnAssertionFails_beforeItsFirstSync() {
        assertEquals( List.of(), doneBThreads(
            "bp.registerBThread('t', function () { bp.ASSERT(false, 'boom'); });") );
    }

    @Test
    public void notWhenAnAssertionFails_afterASync() {
        assertEquals( List.of(), doneBThreads(
            "bp.registerBThread('t', function () { bp.sync({request: bp.Event('a')}); bp.ASSERT(false, 'boom'); });") );
    }

    /** Runs {@code code}, and returns the sorted names of the b-threads reported as done. */
    private static List<String> doneBThreads(String code) {
        List<String> done = Collections.synchronizedList(new ArrayList<>());
        BProgramRunner rnr = new BProgramRunner(new StringBProgram(code));
        rnr.addListener(new BProgramRunnerListenerAdapter() {
            @Override
            public void bthreadDone(BProgram bp, BThreadSyncSnapshot theBThread) {
                done.add(theBThread.getName());
            }
        });
        rnr.run();
        Collections.sort(done);
        return done;
    }
}
/*
 * The MIT License
 *
 * Copyright 2020 michael.
 *
 * Permission is hereby granted, free of charge, to any person obtaining a copy
 * of this software and associated documentation files (the "Software"), to deal
 * in the Software without restriction, including without limitation the rights
 * to use, copy, modify, merge, publish, distribute, sublicense, and/or sell
 * copies of the Software, and to permit persons to whom the Software is
 * furnished to do so, subject to the following conditions:
 *
 * The above copyright notice and this permission notice shall be included in
 * all copies or substantial portions of the Software.
 *
 * THE SOFTWARE IS PROVIDED "AS IS", WITHOUT WARRANTY OF ANY KIND, EXPRESS OR
 * IMPLIED, INCLUDING BUT NOT LIMITED TO THE WARRANTIES OF MERCHANTABILITY,
 * FITNESS FOR A PARTICULAR PURPOSE AND NONINFRINGEMENT. IN NO EVENT SHALL THE
 * AUTHORS OR COPYRIGHT HOLDERS BE LIABLE FOR ANY CLAIM, DAMAGES OR OTHER
 * LIABILITY, WHETHER IN AN ACTION OF CONTRACT, TORT OR OTHERWISE, ARISING FROM,
 * OUT OF OR IN CONNECTION WITH THE SOFTWARE OR THE USE OR OTHER DEALINGS IN
 * THE SOFTWARE.
 */
package il.ac.bgu.cs.bp.bpjs.model;

import static il.ac.bgu.cs.bp.bpjs.TestUtils.traceEventNames;
import il.ac.bgu.cs.bp.bpjs.BPjs;
import il.ac.bgu.cs.bp.bpjs.analysis.DfsBProgramVerifier;
import il.ac.bgu.cs.bp.bpjs.analysis.ExecutionTraceInspection;
import il.ac.bgu.cs.bp.bpjs.analysis.VerificationResult;
import il.ac.bgu.cs.bp.bpjs.analysis.violations.DetectedSafetyViolation;
import il.ac.bgu.cs.bp.bpjs.execution.BProgramRunner;
import il.ac.bgu.cs.bp.bpjs.execution.jsproxy.MapProxy;
import il.ac.bgu.cs.bp.bpjs.execution.listeners.BProgramRunnerListenerAdapter;
import il.ac.bgu.cs.bp.bpjs.execution.listeners.InMemoryEventLoggingListener;
import il.ac.bgu.cs.bp.bpjs.execution.listeners.PrintBProgramRunnerListener;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotEquals;
import static org.junit.Assert.assertTrue;
import org.junit.Test;

/**
 *
 * @author michael
 */
public class BProgramStoreTest {
    
    /**
     * Testing a simple run, with 1 b-thread talking to itself.
     */
    @Test
    public void sanityTest_run() {
        BProgram sut = new ResourceBProgram("bp_store/bpStore_single.js");
        BProgramRunner rnr = new BProgramRunner();
        rnr.addListener(new PrintBProgramRunnerListener());
        var evtListener = rnr.addListener(new InMemoryEventLoggingListener());
        
        rnr.setBProgram(sut);
        rnr.run();

        assertEquals( List.of("0", "1", "2", "3"), evtListener.eventNames() );
    }
    
    @Test
    public void sanityTest_dfs() throws Exception {
        final AtomicBoolean called = new AtomicBoolean();
        
        BProgram sut = new ResourceBProgram("bp_store/bpStore_single.js");
        DfsBProgramVerifier vfr = new DfsBProgramVerifier();
        vfr.addInspection( ExecutionTraceInspection.named("linear", (t) -> {
            if ( t.getLastState().noBThreadsLeft() ) {
                called.set(true);
                assertEquals(
                    List.of("0", "1", "2", "3"),
                    traceEventNames(t)
                );
            }
            return Optional.empty();
        }));
        
        vfr.verify(sut);
        assertTrue( called.get() );   
    }
    
    @Test
    public void readWriteTest() {
        BProgram sut = new ResourceBProgram("bp_store/bpStore_multi_simple.js");
        BProgramRunner rnr = new BProgramRunner();
        rnr.addListener(new PrintBProgramRunnerListener());
        var evtListener = rnr.addListener(new InMemoryEventLoggingListener());
        
        rnr.setBProgram(sut);
        rnr.run();
        
        List<String> eventNames = evtListener.eventNames();
        assertEquals("4/5", eventNames.get(eventNames.size()-1) );
    }
    
    @Test
    public void readWriteTest_dfs() throws Exception {
        final AtomicBoolean called = new AtomicBoolean();
        final AtomicInteger counter = new AtomicInteger();
        
        BProgram sut = new ResourceBProgram("bp_store/bpStore_multi_simple.js");
        DfsBProgramVerifier vfr = new DfsBProgramVerifier();
        vfr.addInspection( ExecutionTraceInspection.named("linear", (t) -> {
            if ( t.getLastState().noBThreadsLeft() ) {
                called.set(true);
                counter.incrementAndGet();
                List<String> names = traceEventNames(t);
                assertEquals(
                    "4/5",
                    names.get(names.size()-1) 
                );
            }
            return Optional.empty();
        }));
        
        vfr.verify(sut);
        assertTrue( called.get() );
        System.out.println("verification call #:" + counter.get());
    }
    
    /**
     * Testing a simple run, with 1 b-thread talking to itself.
     */
    @Test
    public void multipleBThreadHarmony_run() {
        BProgram sut = new ResourceBProgram("bp_store/bpStore_multi.js");
        BProgramRunner rnr = new BProgramRunner();
        rnr.addListener(new PrintBProgramRunnerListener());
        var evtListener = rnr.addListener(new InMemoryEventLoggingListener());
        
        rnr.setBProgram(sut);
        rnr.run();
        
        assertEquals( "(5,5)", evtListener.eventNames().get(evtListener.eventNames().size()-1));
    }
    
    @Test
    public void conflict_run() {
        AtomicBoolean called = new AtomicBoolean();
        AtomicReference<StorageConflictViolation> scvRef = new AtomicReference<>();
        BProgram sut = new ResourceBProgram("bp_store/bpStore_conflict.js");
        BProgramRunner rnr = new BProgramRunner();
        rnr.addListener(new PrintBProgramRunnerListener());
        rnr.addListener( new BProgramRunnerListenerAdapter() {
            @Override
            public void assertionFailed(BProgram bp, SafetyViolationTag theFailedAssertion) {
                called.set(true);
                assertTrue( theFailedAssertion instanceof StorageConflictViolation );
                StorageConflictViolation scv = (StorageConflictViolation) theFailedAssertion;
                StorageConsolidationResult.Conflict conflict = scv.getConflict();
                assertEquals( Set.of("c"), conflict.conflicts.keySet() );
                scvRef.set(scv);
            }
            
        });
        rnr.setBProgram(sut);
        rnr.run();
        assertTrue( called.get() );
        
        assertEquals( scvRef.get(), scvRef.get());
        assertNotEquals( scvRef.get(), "FASFASDFSA" );
        assertNotEquals( scvRef.get(), null );
        StorageConflictViolation scv2 = new StorageConflictViolation(scvRef.get().getConflict(), scvRef.get().getMessage());
        StorageConflictViolation scv3 = new StorageConflictViolation(scvRef.get().getConflict(), "LALALA"); 
        
        StorageConflictViolation scv4 = new StorageConflictViolation(new StorageConsolidationResult.Conflict(new HashMap<>()), "LALddddALA");
        Set<StorageConflictViolation> sscv = new HashSet<>();
        sscv.add(scvRef.get());
        sscv.add(scv2);
        sscv.add(scv3);
        sscv.add(scv4);
        
        assertEquals(3, sscv.size() );
    }
    
    @Test
    public void conflict_dfs() throws Exception {
        BProgram sut = new ResourceBProgram("bp_store/bpStore_conflict.js");
        
        DfsBProgramVerifier vfr = new DfsBProgramVerifier();
        VerificationResult res = vfr.verify(sut);
        
        assertTrue( res.isViolationFound() );
        assertTrue( res.getViolation().get() instanceof DetectedSafetyViolation );
        DetectedSafetyViolation dsv = (DetectedSafetyViolation)res.getViolation().get();
        StorageConflictViolation scv = (StorageConflictViolation) dsv.getDetectedViolation();
        assertEquals( Set.of("c"), scv.getConflict().conflicts.keySet() );
    }
    
    @Test
    public void preRunStorageTest() {
        BProgram sut = new ResourceBProgram("bp_store/bpStore_pre_run.js");
        BProgramRunner rnr = new BProgramRunner();
        var evtListener = rnr.addListener(new InMemoryEventLoggingListener());
                
        rnr.setBProgram(sut);
        rnr.run();
        assertEquals( List.of("Josh", "Agenta Falskog"), evtListener.eventNames() );
    }
    
    @Test
    public void lastLeg_run() {
        BProgram sut = new ResourceBProgram("bp_store/bpStore_lastLegChanges.js");
        BProgramRunner rnr = new BProgramRunner();
        rnr.addListener(new PrintBProgramRunnerListener());
        var evtListener = rnr.addListener(new InMemoryEventLoggingListener());
        
        rnr.setBProgram(sut);
        rnr.run();
        
        assertEquals( List.of("A","B","C","D"), evtListener.eventNames() );
    }
    
    /** As in {@link #lastLeg_run()}: changes a b-thread makes after its last sync are applied. */
    @Test
    public void lastLeg_dfs() throws Exception {
        VerificationResult res = verifyTrace( new ResourceBProgram("bp_store/bpStore_lastLegChanges.js"), List.of("A","B","C","D") );
        assertEquals( 5, res.getScannedStatesCount() );
    }
    
    /** States differ only by the store, so the order of the changes does not matter. */
    @Test
    public void independentChangesDoNotAddStates() throws Exception {
        VerificationResult res = new DfsBProgramVerifier().verify(new StringBProgram(
            "[0, 1, 2, 3].forEach(function (k) { bp.registerBThread('t' + k, function () {" +
            "  while (true) {" +
            "    bp.sync({request: bp.Event('e' + k)});" +
            "    bp.store.put('k' + k, ((bp.store.get('k' + k) || 0) + 1) % 3);" +
            "  } }); });"));
        assertEquals( 256, res.getScannedStatesCount() );
        assertEquals( 1024, res.getScannedEdgesCount() );
    }
    
    /** The second b-thread sleeps while the first event is selected. */
    private static final String READERS =
        "bp.registerBThread('t', function () {" +
        "  bp.sync({request: bp.Event('a')});" +
        "  bp.sync({request: bp.Event('after ' + bp.store.get('last'))});" +
        "});" +
        "bp.registerBThread('sleeper', function () {" +
        "  bp.sync({waitFor: bp.Event('after a')});" +
        "  bp.sync({request: bp.Event('then ' + bp.store.get('last'))});" +
        "});";
    
    @Test
    public void eventModificationsAreSeenByBThreads_run() {
        AtomicInteger calls = new AtomicInteger();
        BProgram sut = new StringBProgram(READERS);
        sut.setStorageModificationStrategy(recordingLastEvent(calls));
        BProgramRunner rnr = new BProgramRunner(sut);
        var evtListener = rnr.addListener(new InMemoryEventLoggingListener());
        rnr.run();
        
        assertEquals( List.of("a", "after a", "then after a"), evtListener.eventNames() );
        assertEquals( 3, calls.get() );
    }
    
    @Test
    public void eventModificationsAreSeenByBThreads_dfs() throws Exception {
        AtomicInteger calls = new AtomicInteger();
        BProgram sut = new StringBProgram(READERS);
        sut.setStorageModificationStrategy(recordingLastEvent(calls));
        VerificationResult res = verifyTrace( sut, List.of("a", "after a", "then after a") );
        
        assertEquals( 4, res.getScannedStatesCount() );
        assertEquals( 3, calls.get() ); // once per edge
    }
    
    /** The modifications of the event are applied first, and then those of the b-threads it resumed. */
    @Test
    public void eventModificationsPrecedeThoseOfBThreads() throws Exception {
        ExecutorService exSvc = BPjs.getExecutorServiceMaker().borrowWithName("BProgramStoreTest");
        try {
            StorageModificationStrategy sms = recordingLastEvent(new AtomicInteger());
            BProgramSyncSnapshot start = new StringBProgram(
                "bp.registerBThread('t', function () {" +
                "  bp.sync({request: bp.Event('a')});" +
                "  bp.store.put('last', bp.store.get('last') + '+t');" +
                "  bp.sync({request: bp.Event('b')});" +
                "});").setup().start(exSvc, sms);
            BProgramSyncSnapshot next = start.triggerEvent(new BEvent("a"), exSvc, List.of(), sms);
            
            assertEquals( "a+t", next.getDataStore().get("last").toString() );
            assertFalse( "the triggered state is not changed", start.getDataStore().containsKey("last") );
        } finally {
            BPjs.getExecutorServiceMaker().returnService(exSvc);
        }
    }
    
    /** The modifications of an event are part of the state it leads to. */
    @Test
    public void eventModificationsAreVerified() throws Exception {
        BProgram sut = new StringBProgram(
            "bp.registerBThread('t', function () { while (true) bp.sync({request: bp.Event('inc')}); });");
        sut.setStorageModificationStrategy(new StorageModificationStrategy() {
            @Override
            public StorageConsolidationResult.Success eventSelected(BEvent event, BProgramSyncSnapshot bpss) {
                int n = ((Number) bpss.getDataStore().getOrDefault("n", 0)).intValue();
                return new StorageConsolidationResult.Success(Map.of("n", new MapProxy.PutValue<>((n + 1) % 3)));
            }
        });
        VerificationResult res = new DfsBProgramVerifier().verify(sut);
        
        assertEquals( 4, res.getScannedStatesCount() ); // no n, and then 1, 2, and 0
        assertEquals( 4, res.getScannedEdgesCount() );
    }
    
    /** The handler reports, as an external event, the value it reads. */
    private static final String HANDLER_READS =
        "bp.store.put('v', 'start');" +
        "bp.registerBThread('interrupted', function () {" +
        "  bp.setInterruptHandler(function (e) {" +
        "    bp.enqueueExternalEvent(bp.Event('handler read ' + bp.store.get('v')));" +
        "  });" +
        "  bp.sync({interrupt: bp.Event('x')});" +
        "});" +
        "bp.registerBThread('writer', function () {" +
        "  bp.store.put('v', 'now');" +
        "  bp.sync({request: bp.Event('x')});" +
        "  bp.sync({waitFor: bp.eventSets.all});" +
        "});";

    @Test
    public void interruptHandlerReadsCurrentStore_run() {
        assertEquals( List.of("x", "handler read now"), runEventNames(new StringBProgram(HANDLER_READS)) );
    }

    @Test
    public void interruptHandlerReadsCurrentStore_dfs() throws Exception {
        assertEquals( Set.of("x", "handler read now"), verifiedEventNames(new StringBProgram(HANDLER_READS)) );
    }

    /** The handler also sees what {@code eventSelected} put in the store for the interrupting event. */
    @Test
    public void interruptHandlerSeesEventModifications() throws Exception {
        String code =
            "bp.registerBThread('interrupted', function () {" +
            "  bp.setInterruptHandler(function (e) {" +
            "    bp.enqueueExternalEvent(bp.Event('handler read ' + bp.store.get('last')));" +
            "  });" +
            "  bp.sync({interrupt: bp.Event('x')});" +
            "});" +
            "bp.registerBThread('requester', function () {" +
            "  bp.sync({request: bp.Event('x')});" +
            "  bp.sync({waitFor: bp.eventSets.all});" +
            "});";
        BProgram sut = new StringBProgram(code);
        sut.setStorageModificationStrategy(recordingLastEvent(new AtomicInteger()));
        assertEquals( List.of("x", "handler read x"), runEventNames(sut) );

        sut = new StringBProgram(code);
        sut.setStorageModificationStrategy(recordingLastEvent(new AtomicInteger()));
        assertEquals( Set.of("x", "handler read x"), verifiedEventNames(sut) );
    }

    /** The reader is resumed by the interrupting event, so it sees the handler's write after its next sync. */
    private static final String HANDLER_WRITES =
        "bp.registerBThread('interrupted', function () {" +
        "  bp.setInterruptHandler(function (e) { bp.store.put('v', 'handler'); });" +
        "  bp.sync({interrupt: bp.Event('x')});" +
        "});" +
        "bp.registerBThread('reader', function () {" +
        "  bp.sync({request: bp.Event('x')});" +
        "  bp.sync({request: bp.Event('b-thread read ' + bp.store.get('v'))});" +
        "  bp.sync({request: bp.Event('then read ' + bp.store.get('v'))});" +
        "});";

    @Test
    public void interruptHandlerWritesAreApplied_run() {
        Set<String> keysSeen = new HashSet<>();
        BProgram sut = new StringBProgram(HANDLER_WRITES);
        sut.setStorageModificationStrategy(new StorageModificationStrategy() {
            @Override
            public StorageConsolidationResult.Success incomingModifications(StorageConsolidationResult.Success modifications,
                    BProgramSyncSnapshot bpss, Set<BThreadSyncSnapshot> nextRoundBThreads) {
                keysSeen.addAll(modifications.updates.keySet());
                return modifications;
            }
        });

        assertEquals( List.of("x", "b-thread read null", "then read handler"), runEventNames(sut) );
        assertEquals( "the strategy sees the handler's write", Set.of("v"), keysSeen );
    }

    @Test
    public void interruptHandlerWritesAreApplied_dfs() throws Exception {
        verifyTrace( new StringBProgram(HANDLER_WRITES), List.of("x", "b-thread read null", "then read handler") );
    }

    /** The handler's write is part of the states that follow, and not of the program object. */
    @Test
    public void interruptHandlerWriteLeavesProgramObjectStore() throws Exception {
        BProgram sut = new StringBProgram(HANDLER_WRITES);
        new BProgramRunner(sut).run();
        assertEquals( Map.of(), sut.getStore() );

        sut = new StringBProgram(HANDLER_WRITES);
        new DfsBProgramVerifier().verify(sut);
        assertEquals( Map.of(), sut.getStore() );
    }

    /** The handler and a b-thread the event resumed write different values to the same key. */
    private static final String HANDLER_CONFLICT =
        "bp.registerBThread('interrupted', function () {" +
        "  bp.setInterruptHandler(function (e) { bp.store.put('v', 'handler'); });" +
        "  bp.sync({interrupt: bp.Event('x')});" +
        "});" +
        "bp.registerBThread('writer', function () {" +
        "  bp.sync({request: bp.Event('x')});" +
        "  bp.store.put('v', 'b-thread');" +
        "  bp.sync({request: bp.Event('y')});" +
        "});";

    @Test
    public void interruptHandlerWriteConflict_run() {
        AtomicReference<SafetyViolationTag> violation = new AtomicReference<>();
        BProgramRunner rnr = new BProgramRunner(new StringBProgram(HANDLER_CONFLICT));
        rnr.addListener( new BProgramRunnerListenerAdapter() {
            @Override
            public void assertionFailed(BProgram bp, SafetyViolationTag theFailedAssertion) {
                violation.set(theFailedAssertion);
            }
        });
        rnr.run();

        assertTrue( violation.get() instanceof StorageConflictViolation );
        assertEquals( Set.of("v"), ((StorageConflictViolation) violation.get()).getConflict().conflicts.keySet() );
    }

    @Test
    public void interruptHandlerWriteConflict_dfs() throws Exception {
        VerificationResult res = new DfsBProgramVerifier().verify(new StringBProgram(HANDLER_CONFLICT));

        assertTrue( res.isViolationFound() );
        DetectedSafetyViolation dsv = (DetectedSafetyViolation) res.getViolation().get();
        StorageConflictViolation scv = (StorageConflictViolation) dsv.getDetectedViolation();
        assertEquals( Set.of("v"), scv.getConflict().conflicts.keySet() );
    }

    /** One event interrupts two b-threads, and each handler writes its own key. */
    @Test
    public void twoInterruptHandlersWrite() throws Exception {
        String code =
            "['h1', 'h2'].forEach(function (name) { bp.registerBThread(name, function () {" +
            "  bp.setInterruptHandler(function (e) { bp.store.put(name, 'by ' + name); });" +
            "  bp.sync({interrupt: bp.Event('x')});" +
            "}); });" +
            readerAfterXY("bp.store.get('h1') + ', ' + bp.store.get('h2')");
        assertEquals( List.of("x", "y", "read by h1, by h2"), runEventNames(new StringBProgram(code)) );
        verifyTrace( new StringBProgram(code), List.of("x", "y", "read by h1, by h2") );
    }

    /** As above, but the two b-threads have the same name and write the same value. */
    @Test
    public void twoInterruptHandlersOfSameNameWriteSameValue() throws Exception {
        String code =
            "[1, 2].forEach(function (id) { bp.registerBThread('interrupted', function () {" +
            "  bp.setInterruptHandler(function (e) { bp.store.put('v', 'handler'); });" +
            "  bp.sync({interrupt: bp.Event('x')}, id);" + // the sync data keeps the b-threads different
            "}); });" +
            readerAfterXY("bp.store.get('v')");
        assertEquals( List.of("x", "y", "read handler"), runEventNames(new StringBProgram(code)) );
        verifyTrace( new StringBProgram(code), List.of("x", "y", "read handler") );
    }

    /** A b-thread that requests {@code x} and {@code y}, and then an event named by the value of {@code expression}. */
    private static String readerAfterXY(String expression) {
        return "bp.registerBThread('reader', function () {" +
               "  bp.sync({request: bp.Event('x')});" +
               "  bp.sync({request: bp.Event('y')});" +
               "  bp.sync({request: bp.Event('read ' + " + expression + ")});" +
               "});";
    }

    /** Runs {@code sut}, and returns the names of the selected events. */
    private static List<String> runEventNames(BProgram sut) {
        BProgramRunner rnr = new BProgramRunner(sut);
        var evtListener = rnr.addListener(new InMemoryEventLoggingListener());
        rnr.run();
        return evtListener.eventNames();
    }

    /**
     * Verifies {@code sut}, and returns the names of the events on its traces. A trace
     * cannot be expected here: verification does not remove a selected external event from the queue.
     */
    private static Set<String> verifiedEventNames(BProgram sut) throws Exception {
        Set<String> names = new HashSet<>();
        DfsBProgramVerifier vfr = new DfsBProgramVerifier();
        vfr.addInspection( ExecutionTraceInspection.named("names", (t) -> {
            names.addAll(traceEventNames(t));
            return Optional.empty();
        }));
        assertFalse( vfr.verify(sut).isViolationFound() );
        return names;
    }

    /** Puts the name of each selected event in the store, under {@code last}. */
    private static StorageModificationStrategy recordingLastEvent(AtomicInteger calls) {
        return new StorageModificationStrategy() {
            @Override
            public StorageConsolidationResult.Success eventSelected(BEvent event, BProgramSyncSnapshot bpss) {
                calls.incrementAndGet();
                return new StorageConsolidationResult.Success(Map.of("last", new MapProxy.PutValue<>(event.getName())));
            }
        };
    }
    
    /** Verifies that {@code sut} has no violation, and a single trace that ends: {@code expected}. */
    private static VerificationResult verifyTrace(BProgram sut, List<String> expected) throws Exception {
        AtomicInteger ended = new AtomicInteger();
        DfsBProgramVerifier vfr = new DfsBProgramVerifier();
        vfr.addInspection( ExecutionTraceInspection.named("ended", (t) -> {
            if ( t.getLastState().noBThreadsLeft() ) {
                ended.incrementAndGet();
                assertEquals( expected, traceEventNames(t) );
            }
            return Optional.empty();
        }));
        VerificationResult res = vfr.verify(sut);
        assertFalse( res.isViolationFound() );
        assertEquals( 1, ended.get() );
        return res;
    }
    
}

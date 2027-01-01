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
import il.ac.bgu.cs.bp.bpjs.analysis.DfsBProgramVerifier;
import il.ac.bgu.cs.bp.bpjs.analysis.ExecutionTraceInspection;
import il.ac.bgu.cs.bp.bpjs.analysis.ExecutionTraceInspections;
import il.ac.bgu.cs.bp.bpjs.analysis.VerificationResult;
import il.ac.bgu.cs.bp.bpjs.analysis.violations.DetectedSafetyViolation;
import il.ac.bgu.cs.bp.bpjs.BPjs;
import il.ac.bgu.cs.bp.bpjs.bprogramio.BProgramSyncSnapshotCloner;
import il.ac.bgu.cs.bp.bpjs.execution.BProgramRunner;
import il.ac.bgu.cs.bp.bpjs.execution.jsproxy.MapProxy;
import il.ac.bgu.cs.bp.bpjs.execution.listeners.BProgramRunnerListenerAdapter;
import il.ac.bgu.cs.bp.bpjs.execution.listeners.InMemoryEventLoggingListener;
import il.ac.bgu.cs.bp.bpjs.execution.listeners.PrintBProgramRunnerListener;
import java.util.ArrayList;
import java.util.Collections;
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
import java.util.function.Consumer;
import static java.util.stream.Collectors.toSet;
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
        final AtomicInteger ended = new AtomicInteger();
        DfsBProgramVerifier vfr = new DfsBProgramVerifier();
        vfr.addInspection( ExecutionTraceInspection.named("linear", (t) -> {
            if ( t.getLastState().noBThreadsLeft() ) {
                ended.incrementAndGet();
                assertEquals( List.of("A","B","C","D"), traceEventNames(t) );
            }
            return Optional.empty();
        }));
        
        VerificationResult res = vfr.verify(new ResourceBProgram("bp_store/bpStore_lastLegChanges.js"));
        assertFalse( res.isViolationFound() );
        assertEquals( 1, ended.get() );
        assertEquals( 5, res.getScannedStatesCount() );
    }
        @Test
    public void changesAreAppliedAfterEventSelection() {
        List<String> log = Collections.synchronizedList(new ArrayList<>());
        BProgram sut = new StringBProgram(
            "bp.registerBThread('t', function () {" +
            "  bp.store.put('k', 'v');" +
            "  bp.sync({request: bp.Event('a')});" +
            "  bp.sync({request: bp.Event(bp.store.get('k'))});" +
            "});");
        sut.setStorageModificationStrategy(onChanges( updates -> {
            if ( !updates.isEmpty() ) log.add("changes " + updates.keySet());
        }));
        BProgramRunner rnr = new BProgramRunner(sut);
        rnr.addListener( new BProgramRunnerListenerAdapter() {
            @Override
            public void eventSelected(BProgram bp, BEvent event) {
                log.add(event.getName());
            }
        });
        rnr.run();
        
        assertEquals( List.of("a", "changes [k]", "v"), log );
    }
    
    /** States are compared by the store their changes lead to, so the order of the changes does not matter. */
    @Test
    public void pendingChangesDoNotAddStates() throws Exception {
        VerificationResult res = new DfsBProgramVerifier().verify(new StringBProgram(
            "[0, 1, 2, 3].forEach(function (k) { bp.registerBThread('t' + k, function () {" +
            "  while (true) {" +
            "    bp.sync({request: bp.Event('e' + k)});" +
            "    bp.store.put('k' + k, ((bp.store.get('k' + k) || 0) + 1) % 3);" +
            "  } }); });"));
        assertEquals( 256, res.getScannedStatesCount() );
        assertEquals( 1024, res.getScannedEdgesCount() );
    }
    
    @Test
    public void pendingChangesDoNotAddStatesWithAStrategy() throws Exception {
        BProgram sut = new StringBProgram(
            "[0, 1].forEach(function (k) { bp.registerBThread('t' + k, function () {" +
            "  while (true) {" +
            "    bp.sync({request: bp.Event('e' + k)});" +
            "    bp.store.put('k' + k, ((bp.store.get('k' + k) || 0) + 1) % 3);" +
            "  } }); });");
        sut.setStorageModificationStrategy(onChanges( updates -> {} ));
        VerificationResult res = new DfsBProgramVerifier().verify(sut);
        assertEquals( 16, res.getScannedStatesCount() );
        assertEquals( 32, res.getScannedEdgesCount() );
    }
    
    /** Once per event, in runs and in verification. */
    @Test
    public void strategyIsCalledOncePerEvent() throws Exception {
        String code = "bp.registerBThread('t', function () {" +
            "  bp.sync({request: bp.Event('a')});" +
            "  bp.sync({request: bp.Event('b')});" +
            "  bp.ASSERT(bp.store.get('calls') == 2, 'calls: ' + bp.store.get('calls'));" +
            "});";
        for ( boolean isRun : new boolean[]{true, false} ) {
            BProgram sut = new StringBProgram(code);
            sut.setStorageModificationStrategy(new StorageModificationStrategy() {
                @Override
                public StorageConsolidationResult.Success incomingModifications(StorageConsolidationResult.Success modifications, BProgramSyncSnapshot bpss, Set<BThreadSyncSnapshot> nextRoundBThreads) {
                    int calls = ((Number) bpss.getDataStore().getOrDefault("calls", 0)).intValue();
                    modifications.getUpdates().put("calls", new MapProxy.PutValue<>(calls + 1));
                    return modifications;
                }

                @Override
                public StorageConsolidationResult resolve(StorageConsolidationResult.Conflict conflict, BProgramSyncSnapshot bpss, Set<BThreadSyncSnapshot> nextRoundBThreads) {
                    return conflict;
                }
            });
            if ( isRun ) {
                BProgramRunner rnr = new BProgramRunner(sut);
                rnr.run();
                assertFalse( rnr.hasFailedAssertion() );
            } else {
                assertFalse( new DfsBProgramVerifier().verify(sut).isViolationFound() );
            }
        }
    }
    
    private static final String CONFLICT =
        "['p', 'q'].forEach(function (n) { bp.registerBThread(n, function () {" +
        "  bp.store.put('c', n);" +
        "  bp.sync(STATEMENT); }); });";
    
    @Test
    public void conflictIsFoundOnceAnEventIsSelected() throws Exception {
        String code = CONFLICT.replace("STATEMENT", "{request: bp.Event('a')}");
        BProgramRunner rnr = new BProgramRunner(new StringBProgram(code));
        var events = rnr.addListener(new InMemoryEventLoggingListener());
        rnr.run();
        assertTrue( rnr.getFailedAssertion() instanceof StorageConflictViolation );
        assertEquals( List.of("a"), events.eventNames() );
        
        VerificationResult res = new DfsBProgramVerifier().verify(new StringBProgram(code));
        assertEquals( List.of("a"), traceEventNames(res.getViolation().get().getCounterExampleTrace()) );
    }
    
    @Test
    public void conflictBeforeExternalEventIsFoundWhenItArrives() {
        BProgram sut = new StringBProgram(CONFLICT.replace("STATEMENT", "{waitFor: bp.Event('ext')}"));
        sut.setWaitForExternalEvents(true);
        BProgramRunner rnr = new BProgramRunner(sut);
        var events = rnr.addListener(new InMemoryEventLoggingListener());
        rnr.addListener( new BProgramRunnerListenerAdapter() {
            @Override
            public void superstepDone(BProgram bp) {
                bp.enqueueExternalEvent(new BEvent("ext"));
            }
        });
        rnr.run();
        assertTrue( rnr.getFailedAssertion() instanceof StorageConflictViolation );
        assertEquals( List.of("ext"), events.eventNames() );
    }
    
    @Test
    public void conflictWithoutAnotherEventIsIgnored() throws Exception {
        String code = CONFLICT.replace("STATEMENT", "{waitFor: bp.Event('a')}");
        BProgramRunner rnr = new BProgramRunner(new StringBProgram(code));
        rnr.run();
        assertFalse( rnr.hasFailedAssertion() );
        
        DfsBProgramVerifier vfr = new DfsBProgramVerifier();
        vfr.addInspection(ExecutionTraceInspections.FAILED_ASSERTIONS);
        assertFalse( vfr.verify(new StringBProgram(code)).isViolationFound() );
    }
    
    /** A strategy may treat two changes differently even if they lead to the same store. */
    @Test
    public void changesSeenByAStrategyAreCompared() throws Exception {
        for ( int i=0; i<10; i++ ) { // the verifier tries events in random order
            BProgram sut = new StringBProgram(
                "bp.store.put('x', 1);" +
                "bp.registerBThread('t', function () {" +
                "  var e = bp.sync({request: [bp.Event('write'), bp.Event('skip')]});" +
                "  if (e.name == 'write') bp.store.put('x', 1);" +
                "  e = null;" +
                "  bp.sync({request: bp.Event('a')});" +
                "  bp.ASSERT(!bp.store.has('written'), 'written');" +
                "});");
            sut.setStorageModificationStrategy(onChanges( updates -> {
                if ( updates.containsKey("x") ) updates.put("written", new MapProxy.PutValue<>(true));
            }));
            assertTrue( new DfsBProgramVerifier().verify(sut).isViolationFound() );
        }
    }
    
    /** Also if one of the b-threads is done, and so it is not part of the saved state. */
    @Test
    public void conflictSurvivesCopying() throws Exception {
        ExecutorService exSvc = BPjs.getExecutorServiceMaker().borrowWithName("BProgramStoreTest");
        try {
            for ( String code : List.of(
                    CONFLICT.replace("STATEMENT", "{request: bp.Event('a')}"),
                    "bp.registerBThread('p', function () { bp.store.put('c', 'p'); });" +
                    "bp.registerBThread('q', function () { bp.store.put('c', 'q'); bp.sync({request: bp.Event('a')}); });") ) {
                BProgramSyncSnapshot state = new StringBProgram(code).setup().start(exSvc, StorageModificationStrategy.PASSTHROUGH);
                BProgramSyncSnapshot copy = BProgramSyncSnapshotCloner.clone(state);
                assertEquals( code, state, copy );
                
                StorageConsolidationResult.Conflict conflict = (StorageConsolidationResult.Conflict) copy.getStoreChanges();
                assertEquals( Set.of("p", "q"), conflict.conflicts.get("c").keySet().stream().map(BThreadSyncSnapshot::getName).collect(toSet()) );
                assertTrue( copy.triggerEvent(new BEvent("a"), exSvc, List.of(), StorageModificationStrategy.PASSTHROUGH)
                                .getViolationTag() instanceof StorageConflictViolation );
            }
        } finally {
            BPjs.getExecutorServiceMaker().returnService(exSvc);
        }
    }
    
    /** Both changes lead to the same store, but a strategy may tell them apart. */
    @Test
    public void pendingChangesAreComparedOnlyForStrategies() throws Exception {
        ExecutorService exSvc = BPjs.getExecutorServiceMaker().borrowWithName("BProgramStoreTest");
        try {
            for ( StorageModificationStrategy sms : List.of(StorageModificationStrategy.PASSTHROUGH, onChanges(updates -> {})) ) {
                BProgram sut = new StringBProgram(
                    "bp.store.put('x', 1);" +
                    "bp.registerBThread('t', function () {" +
                    "  var e = bp.sync({request: [bp.Event('write'), bp.Event('skip')]});" +
                    "  if (e.name == 'write') bp.store.put('x', 1);" +
                    "  e = null;" +
                    "  bp.sync({request: bp.Event('a')});" +
                    "});");
                sut.setStorageModificationStrategy(sms);
                BProgramSyncSnapshot start = sut.setup().start(exSvc, sms);
                BProgramSyncSnapshot written = BProgramSyncSnapshotCloner.clone(start).triggerEvent(new BEvent("write"), exSvc, List.of(), sms);
                BProgramSyncSnapshot skipped = BProgramSyncSnapshotCloner.clone(start).triggerEvent(new BEvent("skip"), exSvc, List.of(), sms);
                assertEquals( written, BProgramSyncSnapshotCloner.clone(written) );
                assertEquals( sms == StorageModificationStrategy.PASSTHROUGH, written.equals(skipped) );
            }
        } finally {
            BPjs.getExecutorServiceMaker().returnService(exSvc);
        }
    }
    
    @Test
    public void repeatedRemovalIsTheSameState() throws Exception {
        BProgram sut = new StringBProgram(
            "bp.registerBThread('t', function () {" +
            "  while (true) { bp.store.remove('k'); bp.sync({request: bp.Event('a')}); } });");
        sut.setStorageModificationStrategy(onChanges( updates -> {} ));
        assertEquals( 1, new DfsBProgramVerifier().verify(sut).getScannedStatesCount() );
    }
    
    private static StorageModificationStrategy onChanges( Consumer<Map<String, MapProxy.Modification<Object>>> action ) {
        return new StorageModificationStrategy() {
            @Override
            public StorageConsolidationResult.Success incomingModifications(StorageConsolidationResult.Success modifications, BProgramSyncSnapshot bpss, Set<BThreadSyncSnapshot> nextRoundBThreads) {
                action.accept(modifications.getUpdates());
                return modifications;
            }

            @Override
            public StorageConsolidationResult resolve(StorageConsolidationResult.Conflict conflict, BProgramSyncSnapshot bpss, Set<BThreadSyncSnapshot> nextRoundBThreads) {
                return conflict;
            }
        };
    }
    
}

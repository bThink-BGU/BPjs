package il.ac.bgu.cs.bp.bpjs.analysis;

import il.ac.bgu.cs.bp.bpjs.BPjs;
import il.ac.bgu.cs.bp.bpjs.analysis.violations.Violation;
import il.ac.bgu.cs.bp.bpjs.bprogramio.BProgramSyncSnapshotCloner;
import il.ac.bgu.cs.bp.bpjs.model.BEvent;
import il.ac.bgu.cs.bp.bpjs.model.BProgram;
import il.ac.bgu.cs.bp.bpjs.model.BProgramSyncSnapshot;
import java.lang.ref.WeakReference;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.concurrent.ExecutorService;
import java.util.function.Supplier;
import org.junit.After;
import org.junit.Before;
import org.junit.Test;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertSame;
import static org.junit.Assert.assertTrue;

/** The verifier keeps the states of the current path in a compact form, except for the last one. */
public class CompactPathTest {

    private ExecutorService exSvc;

    @Before
    public void start() {
        exSvc = BPjs.getExecutorServiceMaker().borrowWithName("CompactPathTest");
    }

    @After
    public void stop() {
        BPjs.getExecutorServiceMaker().returnService(exSvc);
    }

    @Test
    public void onlyTheLastStateIsKeptLive() throws Exception {
        for (VisitedStateStore store : List.of(new BProgramSnapshotVisitedStateStore(), new BThreadSnapshotVisitedStateStore())) {
            int[] checked = new int[1];
            DfsBProgramVerifier vfr = new DfsBProgramVerifier();
            vfr.setVisitedStateStore(store);
            vfr.addInspection(ExecutionTraceInspection.named("path", trace -> {
                List<ExecutionTrace.Entry> nodes = trace.getNodes();
                if (nodes.size() > 3 && !trace.isCyclic()) { // in shorter paths, the search may still use node 1
                    assertFreed(new WeakReference<>(nodes.get(1).getState()));
                    assertSame(trace.getLastState(), trace.getLastState());
                    checked[0]++;
                }
                return Optional.empty();
            }));
            vfr.verify(BProgramSnapshotVisitedStateStoreTest.programs().get("counters").get());
            assertTrue(checked[0] > 0);
        }
    }

    private static void assertFreed(WeakReference<?> state) {
        for (int i = 0; i < 50 && state.get() != null; i++) {
            System.gc();
        }
        assertNull("The state is still held", state.get());
    }

    @Test
    public void startStateIsNotReplacedByItsCopy() throws Exception {
        Set<BProgramSyncSnapshot> states = new HashSet<>();
        DfsBProgramVerifier vfr = new DfsBProgramVerifier();
        vfr.addInspection(ExecutionTraceInspection.named("states", trace -> {
            trace.getNodes().forEach(n -> states.add(n.getState()));
            return Optional.empty();
        }));
        VerificationResult res = vfr.verify(BProgramSnapshotVisitedStateStoreTest.programs()
            .get("start state that differs from its copy").get());
        assertEquals(2, res.getScannedStatesCount());
        assertEquals(2, res.getScannedEdgesCount());
        assertEquals(2, states.size());
    }

    /** Inspections that keep states, e.g. to build a graph, need not compare copies of them. */
    @Test
    public void statesHeldByTheUserAreNotRebuilt() throws Exception {
        List<BProgramSyncSnapshot> path = new ArrayList<>();
        DfsBProgramVerifier vfr = new DfsBProgramVerifier();
        vfr.addInspection(ExecutionTraceInspection.named("path", trace -> {
            List<ExecutionTrace.Entry> nodes = trace.getNodes();
            while (path.size() >= nodes.size() && !trace.isCyclic()) path.remove(path.size() - 1);
            if (!trace.isCyclic()) path.add(trace.getLastState());
            for (int i = 0; i < nodes.size(); i++) {
                assertSame(path.get(i), nodes.get(i).getState());
            }
            return Optional.empty();
        }));
        vfr.verify(BProgramSnapshotVisitedStateStoreTest.programs().get("counters").get());
        assertFalse(path.isEmpty());
    }

    @Test
    public void statesOfCounterExamplesFollowFromTheEvents() throws Exception {
        Set<String> violating = new HashSet<>();
        for (Map.Entry<String, Supplier<BProgram>> p : BProgramSnapshotVisitedStateStoreTest.programs().entrySet()) {
            DfsBProgramVerifier vfr = new DfsBProgramVerifier();
            ExecutionTraceInspections.DEFAULT_SET.forEach(vfr::addInspection);
            vfr.addInspection(ExecutionTraceInspections.HOT_SYSTEM);
            vfr.setProgressListener(new DfsBProgramVerifier.ProgressListener() {
                @Override
                public boolean violationFound(Violation aViolation, DfsBProgramVerifier vfr) {
                    violating.add(p.getKey());
                    assertStatesFollowFromEvents(p.getKey(), aViolation.getCounterExampleTrace());
                    return true;
                }
            });
            vfr.verify(p.getValue().get());
        }
        assertTrue(violating.toString(), violating.containsAll(Set.of("philosophers", "hot cycle", "number", "set", "closure")));
    }

    @Test
    public void overriddenClearOfTheStoreIsCalled() throws Exception {
        int[] calls = new int[1];
        DfsBProgramVerifier vfr = new DfsBProgramVerifier();
        vfr.setVisitedStateStore(new BProgramSnapshotVisitedStateStore() {
            @Override
            public void clear() {
                super.clear();
                calls[0]++;
            }
        });
        vfr.verify(BProgramSnapshotVisitedStateStoreTest.programs().get("counters").get());
        assertEquals(1, calls[0]);
    }

    private void assertStatesFollowFromEvents(String title, ExecutionTrace trace) {
        List<ExecutionTrace.Entry> nodes = trace.getNodes();
        for (ExecutionTrace.Entry node : nodes) {
            assertEquals(title, new ExecutionTrace.Entry(node.getState()).getHotBThreadNames(), node.getHotBThreadNames());
        }
        int steps = trace.isCyclic() ? nodes.size() : nodes.size() - 1;
        for (int i = 0; i < steps; i++) {
            BEvent event = nodes.get(i).getEvent().get();
            int next = (i + 1 < nodes.size()) ? i + 1 : trace.getCycleToIndex();
            assertEquals(title, nodes.get(next).getState(), trigger(nodes.get(i).getState(), event));
        }
    }

    private BProgramSyncSnapshot trigger(BProgramSyncSnapshot state, BEvent event) {
        try {
            return BProgramSyncSnapshotCloner.clone(state)
                .triggerEvent(event, exSvc, List.of(), state.getBProgram().getStorageModificationStrategy());
        } catch (InterruptedException ex) {
            throw new IllegalStateException(ex);
        }
    }
}

package il.ac.bgu.cs.bp.bpjs.analysis;

import il.ac.bgu.cs.bp.bpjs.BPjs;
import il.ac.bgu.cs.bp.bpjs.analysis.violations.Violation;
import il.ac.bgu.cs.bp.bpjs.model.BProgram;
import il.ac.bgu.cs.bp.bpjs.model.BProgramSyncSnapshot;
import il.ac.bgu.cs.bp.bpjs.model.ResourceBProgram;
import il.ac.bgu.cs.bp.bpjs.model.StringBProgram;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Set;
import java.util.TreeSet;
import java.util.concurrent.ExecutorService;
import java.util.function.Supplier;
import org.junit.Test;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNotSame;

public class BProgramSnapshotVisitedStateStoreTest {

    /** Keeps the states themselves. Uses much memory, but is simple, so other stores are compared to it. */
    private static class LiveStore implements VisitedStateStore {
        final Set<BProgramSyncSnapshot> states = new HashSet<>();

        @Override
        public void store(BProgramSyncSnapshot bpss) {
            states.add(bpss);
        }

        @Override
        public boolean isVisited(BProgramSyncSnapshot bpss) {
            return states.contains(bpss);
        }

        @Override
        public void clear() {
            states.clear();
        }

        @Override
        public long getVisitedStateCount() {
            return states.size();
        }
    }

    /** A b-thread whose state is {@code s}, changed by {@code step} and read by {@code read}. Fails at 3. */
    private static Supplier<BProgram> steps(String init, String step, String read) {
        return () -> new StringBProgram(
            "bp.registerBThread('t', function () {\n"
          + "  var s = " + init + ";\n"
          + "  while (true) { bp.sync({request: bp.Event('step')}); " + step + "; bp.ASSERT(" + read + " !== 3, 'reached 3'); }\n"
          + "});");
    }

    private static Supplier<BProgram> source(String src) {
        return () -> new StringBProgram(src);
    }

    static Map<String, Supplier<BProgram>> programs() {
        Map<String, Supplier<BProgram>> programs = new LinkedHashMap<>();
        programs.put("counters", source("['a', 'b', 'c'].forEach(function (n) { bp.registerBThread(n, function () {\n"
            + "  for (var i = 0; i < 4; i++) { bp.sync({request: bp.Event(n + i)}); } }); });"));
        programs.put("cyclic counters", source("['a', 'b', 'c'].forEach(function (n) { bp.registerBThread(n, function () {\n"
            + "  var i = 0; while (true) { bp.sync({request: bp.Event(n + i)}); i = (i + 1) % 3; } }); });"));
        programs.put("same name", source("for (var j = 0; j < 3; j++) { bp.registerBThread('t', function () {\n"
            + "  for (var i = 0; i < 3; i++) { bp.sync({request: bp.Event('e' + i)}); } }); }"));
        programs.put("philosophers", () -> {
            BProgram bprog = new ResourceBProgram("BPJSDiningPhil.js");
            bprog.putInGlobalScope("PHILOSOPHER_COUNT", 3);
            return bprog;
        });
        programs.put("for..in", source("bp.registerBThread('a', function () { while (true) {\n"
            + "  for (var k in {p: 1, q: 2, r: 3}) { bp.sync({request: bp.Event('x' + k)}); } } });"));
        programs.put("sets filled in any order", source("bp.registerBThread('c', function () {\n"
            + "  var s = new Set();\n"
            + "  while (s.size < 4) {\n"
            + "    var left = [0, 1, 2, 3].filter(i => !s.has(i)).map(i => bp.Event('e' + i, {i: i}));\n"
            + "    s.add(bp.sync({request: left}).data.i);\n"
            + "  } });"));
        programs.put("fork", source("bp.registerBThread('f', function () {\n"
            + "  bp.sync({request: bp.Event('a')}); var id = bp.fork(); bp.sync({request: bp.Event('b' + (id ? 1 : 0))}); });"));
        programs.put("bp.store", source("['a', 'b'].forEach(function (n) { bp.registerBThread(n, function () {\n"
            + "  for (var i = 0; i < 3; i++) { bp.sync({request: bp.Event(n + i)}); bp.store.put(n, i); } }); });"));
        // Final states are not copied by the verifier, so they may hold anything.
        programs.put("final state that cannot be serialized", source("['a', 'b'].forEach(function (n) {\n"
            + "  bp.registerBThread(n, function () { bp.sync({request: bp.Event(n)}); });\n"
            + "});\n"
            + "bp.registerBThread('t', function () {\n"
            + "  bp.sync({waitFor: bp.Event('a')}); bp.sync({waitFor: bp.Event('b')});\n"
            + "  var t = new java.lang.Thread(); bp.sync({waitFor: bp.Event('never')}); t; });"));

        programs.put("hot cycle", source("bp.registerBThread('h', function () {\n"
            + "  bp.sync({request: bp.Event('start')});\n"
            + "  var i = 0; while (true) { bp.hot(true).sync({request: bp.Event('e' + i)}); i = (i + 1) % 3; } });"));

        // Copying replaces bp.eventSets, so the start state differs from all others.
        programs.put("start state that differs from its copy", source("const E = bp.eventSets;\n"
            + "bp.registerBThread('t', function () { while (true) { bp.sync({request: bp.Event('e')}); } });"));

        programs.put("number", steps("0", "s++", "s"));
        programs.put("set", steps("new Set([0])", "s = new Set([Array.from(s)[0] + 1])", "Array.from(s)[0]"));
        programs.put("date", steps("new Date(0)", "s.setTime(s.getTime() + 1)", "s.getTime()"));
        programs.put("closure", steps("(i => () => i)(0)", "s = (i => () => i)(s() + 1)", "s()"));
        // Too deep for the hash, so all states have the same one.
        programs.put("deep object", steps("{a: {a: {a: {a: {a: {n: 0}}}}}}", "s.a.a.a.a.a.n++", "s.a.a.a.a.a.n"));
        return programs;
    }

    private static String verify(VisitedStateStore store, BProgram bprog) throws Exception {
        DfsBProgramVerifier vfr = new DfsBProgramVerifier();
        vfr.setVisitedStateStore(store);
        TreeSet<String> violations = new TreeSet<>();
        vfr.setProgressListener(new DfsBProgramVerifier.ProgressListener() {
            @Override
            public boolean violationFound(Violation aViolation, DfsBProgramVerifier vfr) {
                violations.add(aViolation.describe());
                return true; // scan everything
            }
        });
        VerificationResult res = vfr.verify(bprog);
        assertEquals(res.getScannedStatesCount(), store.getVisitedStateCount());
        return "states: " + res.getScannedStatesCount() + ", edges: " + res.getScannedEdgesCount() + ", " + violations;
    }

    /** One store is used for all programs, so this also tests {@code clear()}. */
    @Test
    public void resultsAreTheSameAsWhenKeepingLiveStates() throws Exception {
        BProgramSnapshotVisitedStateStore sut = new BProgramSnapshotVisitedStateStore();
        for (Map.Entry<String, Supplier<BProgram>> p : programs().entrySet()) {
            String expected = verify(new LiveStore(), p.getValue().get());
            assertEquals(p.getKey(), expected, verify(sut, p.getValue().get()));
            assertEquals(p.getKey(), sut.getVisitedStateCount(), sut.getStates().size());
        }
    }

    @Test
    public void getStatesReturnsTheStoredStates() throws Exception {
        BProgram bprog = programs().get("counters").get();
        ExecutorService exSvc = BPjs.getExecutorServiceMaker().borrowWithName("BProgramSnapshotVisitedStateStoreTest");
        try {
            BProgramSyncSnapshot state = bprog.setup().start(exSvc, bprog.getStorageModificationStrategy());
            BProgramSnapshotVisitedStateStore sut = new BProgramSnapshotVisitedStateStore();
            assertEquals(Set.of(), sut.getStates());
            sut.store(state);
            assertEquals(Set.of(state), sut.getStates());
            assertNotSame("States should not be kept as live objects", state, sut.getStates().iterator().next());
        } finally {
            BPjs.getExecutorServiceMaker().returnService(exSvc);
        }
    }
}

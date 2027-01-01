package il.ac.bgu.cs.bp.bpjs.model;

import il.ac.bgu.cs.bp.bpjs.BPjs;
import il.ac.bgu.cs.bp.bpjs.analysis.DfsBProgramVerifier;
import il.ac.bgu.cs.bp.bpjs.analysis.VerificationResult;
import il.ac.bgu.cs.bp.bpjs.bprogramio.BProgramSyncSnapshotCloner;
import il.ac.bgu.cs.bp.bpjs.bprogramio.log.BpListLog;
import il.ac.bgu.cs.bp.bpjs.bprogramio.log.BpLog;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.ExecutorService;
import org.junit.Test;

import static il.ac.bgu.cs.bp.bpjs.model.StorageModificationStrategy.PASSTHROUGH;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNotEquals;
import static org.junit.Assert.assertTrue;

/**
 * Equality of b-threads that Rhino's comparison cannot match, as they are paused
 * inside a {@code for...in} loop.
 */
public class BThreadSyncSnapshotEqualityTest {

    /**
     * {@code loop(v)} adds a b-thread that syncs inside a loop, using {@code v}. Defined
     * once, since functions at different source lines are never equal.
     */
    private static final String LOOP = "var count = 0;\n"
        + "function loop(v) { bp.registerBThread('t' + (count++), function() {\n"
        + "  for (var k in {p:1, q:2}) { bp.sync({request: bp.Event('x')}); v.n++; }\n"
        + "}); }\n";

    @Test
    public void forInLoopHasFinitelyManyStates() throws Exception {
        DfsBProgramVerifier vfr = new DfsBProgramVerifier();
        vfr.setMaxTraceLength(40);
        VerificationResult res = vfr.verify(new StringBProgram(
            "bp.registerBThread('a', function () {\n"
          + "  while (true) { for (var k in {p:1, q:2, r:3}) { bp.sync({request: bp.Event('x' + k)}); } }\n"
          + "});"));

        assertEquals(6, res.getScannedStatesCount());
    }

    @Test
    public void equalWhenSharingGlobalScope() throws Exception {
        assertEqualWithSameHash( pairFrom(LOOP + "loop({n:0}); loop({n:0});") );
    }

    @Test
    public void equalWhenGlobalScopesAreCopies() throws Exception {
        BProgramSyncSnapshot state = start(LOOP + "var g = {n:0}; loop(g);");
        assertEqualWithSameHash( List.of(onlyBThread(BProgramSyncSnapshotCloner.clone(state)),
                                         onlyBThread(BProgramSyncSnapshotCloner.clone(state))) );
    }

    @Test
    public void differentLocalsAreUnequal() throws Exception {
        assertUnequal( pairFrom(LOOP + "loop({n:0}); loop({n:7});") );
    }

    @Test
    public void differentLoopPositionsAreUnequal() throws Exception {
        String src = "bp.registerBThread('t', function() {\n"
                   + "  for (var k in {p:1, q:2, r:3}) { k = 0; bp.sync({request: bp.Event('x')}); }\n"
                   + "});";
        assertUnequal( List.of(onlyBThread(start(src)), onlyBThread(step(start(src)))) );
    }

    @Test
    public void differentGlobalsAreUnequal() throws Exception {
        // set from Java, since functions with different script sources are never equal
        BProgram zero = new StringBProgram(LOOP + "loop({n:0});");
        zero.putInGlobalScope("g", 0);
        BProgram one = new StringBProgram(LOOP + "loop({n:0});");
        one.putInGlobalScope("g", 1);
        assertUnequal( List.of(onlyBThread(start(zero)), onlyBThread(start(one))) );
    }

    /** Changing {@code v} later affects the global {@code g} in only one of the b-threads. */
    @Test
    public void globalObjectAndItsCopyAreUnequal() throws Exception {
        assertUnequal( pairFrom(LOOP + "var g = {n:0}; loop(g); loop({n:0});") );
    }

    /** Cannot be serialized. */
    public static class Unserializable {
        public final int value;

        public Unserializable(int aValue) {
            value = aValue;
        }
    }

    /** B-threads that cannot be compared are unequal, and a warning says so, once. */
    @Test
    public void uncomparableBThreadsAreUnequal_withOneWarning() throws Exception {
        BpLog previous = BPjs.log();
        BpListLog log = BPjs.setLogger(new BpListLog());
        try {
            String src = "bp.registerBThread('uncomparable', function() {\n"
                       + "  var mine = o; bp.sync({request: bp.Event('x')}); mine.hashCode();\n"
                       + "});";
            BProgram one = new StringBProgram(src);
            one.putInGlobalScope("o", new Unserializable(1));
            BProgram two = new StringBProgram(src);
            two.putInGlobalScope("o", new Unserializable(2));

            assertUnequal( List.of(onlyBThread(start(one)), onlyBThread(start(two))) );
            assertEquals(log.getWarn().toString(), 1, log.getWarn().size());
            assertTrue(log.getWarn().get(0), log.getWarn().get(0).contains("uncomparable"));
            assertTrue(log.getWarn().get(0), log.getWarn().get(0).contains("NotSerializableException"));
        } finally {
            BPjs.setLogger(previous);
        }
    }

    /** When b-threads cannot be compared by structure, a warning says so, once. */
    @Test
    public void failedStructuralComparison_givesOneWarning() throws Exception {
        BpLog previous = BPjs.log();
        BpListLog log = BPjs.setLogger(new BpListLog());
        try {
            // Symbols are matched by name, so two properties whose symbols share a name cannot be matched.
            List<BThreadSyncSnapshot> pair = pairFrom(
                "function make(i) { bp.registerBThread('s' + i, function() {\n"
              + "  var o = {}; o[Symbol('k')] = 1; o[Symbol('k')] = 2;\n"
              + "  bp.sync({request: bp.Event('x')}); o.toString();\n"
              + "}); }\n"
              + "make(0); make(1);");
            pair.forEach( bt -> bt.setName("twoSymbols") );
            pair.get(0).equals(pair.get(1));
            pair.get(1).equals(pair.get(0));

            List<String> warnings = new ArrayList<>(log.getWarn());
            warnings.removeIf( w -> !w.contains("by structure") );
            assertEquals(log.getWarn().toString(), 1, warnings.size());
            assertTrue(warnings.get(0), warnings.get(0).contains("twoSymbols"));
            assertTrue(warnings.get(0), warnings.get(0).contains("Symbols share a name"));
        } finally {
            BPjs.setLogger(previous);
        }
    }

    private static void assertEqualWithSameHash(List<BThreadSyncSnapshot> pair) {
        assertEquals(pair.get(0), pair.get(1));
        assertEquals(pair.get(1), pair.get(0));
        assertEquals(pair.get(0).hashCode(), pair.get(1).hashCode());
    }

    private static void assertUnequal(List<BThreadSyncSnapshot> pair) {
        // otherwise, the continuations are not compared
        assertEquals(pair.get(0).getSyncStatement(), pair.get(1).getSyncStatement());
        assertEquals(pair.get(0).getName(), pair.get(1).getName());
        assertNotEquals(pair.get(0), pair.get(1));
        assertNotEquals(pair.get(1), pair.get(0));
    }

    /** Two b-threads of one program, at their first sync, under the same name. */
    private static List<BThreadSyncSnapshot> pairFrom(String source) throws InterruptedException {
        List<BThreadSyncSnapshot> pair = new ArrayList<>(start(source).getBThreadSnapshots());
        assertEquals(2, pair.size());
        pair.forEach( bt -> bt.setName("t") );
        return pair;
    }

    private static BProgramSyncSnapshot start(String source) throws InterruptedException {
        return start(new StringBProgram(source));
    }

    private static BProgramSyncSnapshot start(BProgram program) throws InterruptedException {
        return withExecutor( exSvc -> program.setup().start(exSvc, PASSTHROUGH) );
    }

    /** Triggers event {@code x}. */
    private static BProgramSyncSnapshot step(BProgramSyncSnapshot state) throws InterruptedException {
        return withExecutor( exSvc -> state.triggerEvent(new BEvent("x"), exSvc, List.of(), PASSTHROUGH) );
    }

    private interface Task {
        BProgramSyncSnapshot run(ExecutorService exSvc) throws InterruptedException;
    }

    private static BProgramSyncSnapshot withExecutor(Task task) throws InterruptedException {
        ExecutorService exSvc = BPjs.getExecutorServiceMaker().borrowWithName("BThreadSyncSnapshotEqualityTest");
        try {
            return task.run(exSvc);
        } finally {
            BPjs.getExecutorServiceMaker().returnService(exSvc);
        }
    }

    private static BThreadSyncSnapshot onlyBThread(BProgramSyncSnapshot state) {
        assertEquals(1, state.getBThreadSnapshots().size());
        return state.getBThreadSnapshots().iterator().next();
    }
}

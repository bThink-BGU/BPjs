package il.ac.bgu.cs.bp.bpjs.bprogramio;

import il.ac.bgu.cs.bp.bpjs.BPjs;
import il.ac.bgu.cs.bp.bpjs.model.BEvent;
import il.ac.bgu.cs.bp.bpjs.model.BProgram;
import il.ac.bgu.cs.bp.bpjs.model.BProgramSyncSnapshot;
import il.ac.bgu.cs.bp.bpjs.model.BThreadSyncSnapshot;
import il.ac.bgu.cs.bp.bpjs.model.StringBProgram;
import java.io.IOException;
import java.io.StreamCorruptedException;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Set;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import org.junit.After;
import org.junit.Before;
import org.junit.Test;
import org.mozilla.javascript.Context;
import org.mozilla.javascript.Function;

import static il.ac.bgu.cs.bp.bpjs.model.StorageModificationStrategy.PASSTHROUGH;
import static java.util.Collections.emptySet;
import static org.junit.Assert.assertArrayEquals;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertTrue;
import static org.junit.Assert.fail;

public class SerializationBaselineTest {

    /** Where the fingerprint ends: magic number, version, SHA-256. */
    private static final int FINGERPRINT_END = 4 + 1 + 32;

    private static final String COUNTER =
        "var g = 1;\n" +
        "function readG() { return g; }\n" +
        "bp.registerBThread('counter', function(){\n" +
        "  for (var i = 0; i < 3; i++) {\n" +
        "    g = g + 1;\n" +
        "    bp.sync({request: bp.Event('i' + i + 'g' + g)});\n" +
        "  }\n" +
        "});";

    private ExecutorService exSvc;

    @Before
    public void setUp() {
        exSvc = Executors.newFixedThreadPool(2);
    }

    @After
    public void tearDown() {
        exSvc.shutdownNow();
    }

    private static BEvent onlyEvent(BProgramSyncSnapshot snapshot) {
        Set<BEvent> events = snapshot.getBProgram().getEventSelectionStrategy().selectableEvents(snapshot);
        assertEquals(1, events.size());
        return events.iterator().next();
    }

    private BProgramSyncSnapshot advance(BProgramSyncSnapshot snapshot) throws InterruptedException {
        return snapshot.triggerEvent(onlyEvent(snapshot), exSvc, emptySet(), PASSTHROUGH);
    }

    /** Runs a snapshot that always has a single possible event to its end. */
    private List<String> runToEnd(BProgramSyncSnapshot snapshot) throws InterruptedException {
        List<String> names = new ArrayList<>();
        while (!snapshot.noBThreadsLeft()) {
            names.add(onlyEvent(snapshot).getName());
            snapshot = advance(snapshot);
        }
        return names;
    }

    private static Object call(Function fn) {
        try (Context cx = BPjs.enterRhinoContext()) {
            return Context.jsToJava(fn.call(cx, fn.getParentScope(), fn.getParentScope(), new Object[0]), Integer.class);
        }
    }

    @Test
    public void snapshotBeforeStartIsRestored() throws Exception {
        BProgram bprog = new StringBProgram(COUNTER);
        BProgramSyncSnapshot seed = bprog.setup();
        BProgramIO sut = new BProgramIO(bprog);
        SerializationBaseline baseline = sut.captureBaseline();

        BProgramSyncSnapshot restored = sut.deserialize(sut.serialize(seed, baseline), baseline);

        assertEquals(Arrays.asList("i0g2", "i1g3", "i2g4"), runToEnd(restored.start(exSvc, PASSTHROUGH)));
    }

    @Test
    public void snapshotWithoutBThreadsIsRestored() throws Exception {
        BProgram bprog = new StringBProgram("bp.store.put('key', 'value');");
        BProgramSyncSnapshot seed = bprog.setup();
        BProgramIO sut = new BProgramIO(bprog);
        SerializationBaseline baseline = sut.captureBaseline();
        bprog.enqueueExternalEvent(new BEvent("External1"));
        bprog.enqueueExternalEvent(new BEvent("External2"));
        BProgramSyncSnapshot started = seed.start(exSvc, PASSTHROUGH);

        BProgramSyncSnapshot restored = sut.deserialize(sut.serialize(started, baseline), baseline);

        assertTrue(restored.noBThreadsLeft());
        assertEquals(Arrays.asList(new BEvent("External1"), new BEvent("External2")), restored.getExternalEvents());
        assertEquals("value", restored.getDataStore().get("key"));
    }

    @Test
    public void baselineCapturedLateIsStillExact() throws Exception {
        BProgram bprog = new StringBProgram(COUNTER);
        BProgramSyncSnapshot running = advance(bprog.setup().start(exSvc, PASSTHROUGH));
        BProgramIO sut = new BProgramIO(bprog);
        SerializationBaseline baseline = sut.captureBaseline();

        BProgramSyncSnapshot restored = sut.deserialize(sut.serialize(running, baseline), baseline);

        assertEquals(running, restored);
        assertEquals(Arrays.asList("i1g3", "i2g4"), runToEnd(restored));
    }

    @Test
    public void oneBaselineServesManyThreads() throws Exception {
        BProgram bprog = new StringBProgram(COUNTER);
        BProgramSyncSnapshot seed = bprog.setup();
        SerializationBaseline baseline = new BProgramIO(bprog).captureBaseline();
        BProgramSyncSnapshot running = seed.start(exSvc, PASSTHROUGH);

        ExecutorService pool = Executors.newFixedThreadPool(8);
        try {
            List<Future<BProgramSyncSnapshot>> results = new ArrayList<>();
            for (int i = 0; i < 40; i++) {
                results.add(pool.submit(() -> {
                    BProgramIO io = new BProgramIO(bprog);
                    return io.deserialize(io.serialize(running, baseline), baseline);
                }));
            }
            for (Future<BProgramSyncSnapshot> result : results) {
                assertEquals(running, result.get());
            }
        } finally {
            pool.shutdownNow();
        }
    }

    @Test
    public void functionKeepsGlobalValueFromSaveTime() throws Exception {
        BProgram bprog = new StringBProgram(COUNTER);
        bprog.setup();
        BProgramIO sut = new BProgramIO(bprog);
        SerializationBaseline baseline = sut.captureBaseline();
        Function readG = bprog.getFromGlobalScope("readG", Function.class).get();

        bprog.putInGlobalScope("g", 2);
        byte[] saved = sut.serializeFunction(readG, baseline);
        bprog.putInGlobalScope("g", 3);

        assertEquals(3, call(readG));
        assertEquals(2, call(sut.deserializeFunction(saved, baseline)));
    }

    @Test
    public void functionKeepsVariablesFromAroundIt() throws Exception {
        BProgram bprog = new StringBProgram(
            "function make(n) { return function() { n = n + 1; return n; }; }\n var next = make(5);");
        bprog.setup();
        BProgramIO sut = new BProgramIO(bprog);
        SerializationBaseline baseline = sut.captureBaseline();
        Function next = bprog.getFromGlobalScope("next", Function.class).get();
        assertEquals(6, call(next));

        Function restored = sut.deserializeFunction(sut.serializeFunction(next, baseline), baseline);

        assertEquals(7, call(restored));
        assertEquals("The original must not be affected", 7, call(next));
    }

    @Test
    public void bthreadRoundTrip() throws Exception {
        BProgram bprog = new StringBProgram(COUNTER);
        BProgramSyncSnapshot seed = bprog.setup();
        BProgramIO sut = new BProgramIO(bprog);
        SerializationBaseline baseline = sut.captureBaseline();
        BProgramSyncSnapshot running = seed.start(exSvc, PASSTHROUGH);
        BThreadSyncSnapshot bthread = running.getBThreadSnapshots().iterator().next();

        BThreadSyncSnapshot restored = sut.deserializeBThread(
            sut.serializeBThread(bthread, baseline), running.getDataStore(), baseline);

        assertEquals(bthread, restored);
    }

    @Test
    public void loadsInAnotherProgramInstance() throws Exception {
        BProgram first = new StringBProgram(COUNTER);
        BProgramSyncSnapshot seed = first.setup();
        BProgramIO firstIO = new BProgramIO(first);
        SerializationBaseline baseline = firstIO.captureBaseline();
        byte[] saved = firstIO.serialize(advance(seed.start(exSvc, PASSTHROUGH)), baseline);
        byte[] baselineBytes = baseline.toBytes();

        // Not set up, since that would also register new b-threads.
        BProgram second = new StringBProgram(COUNTER);
        BProgramSyncSnapshot restored = new BProgramIO(second)
            .deserialize(saved, SerializationBaseline.fromBytes(baselineBytes));

        assertEquals(Arrays.asList("i1g3", "i2g4"), runToEnd(restored));
    }

    @Test
    public void baselineBytesAreStable() throws Exception {
        BProgram bprog = new StringBProgram(COUNTER);
        bprog.setup();
        byte[] bytes = new BProgramIO(bprog).captureBaseline().toBytes();
        assertArrayEquals(bytes, SerializationBaseline.fromBytes(bytes).toBytes());
    }

    @Test
    public void manyFunctionsSnapshotIsSmall() throws Exception {
        StringBuilder source = new StringBuilder();
        for (int i = 0; i < 300; i++) {
            source.append("function lib").append(i).append("(a,b){ var s=0; for(var q=0;q<a;q++){ s+=b*q+")
                  .append(i).append("; } return 'r").append(i).append("'+s; }\n");
        }
        BProgram bprog = new StringBProgram(source + COUNTER);
        BProgramSyncSnapshot seed = bprog.setup();
        BProgramIO sut = new BProgramIO(bprog);
        SerializationBaseline baseline = sut.captureBaseline();

        BProgramSyncSnapshot fromRun = advance(seed.start(exSvc, PASSTHROUGH));
        assertSmall("normal run", sut, fromRun, baseline);

        BProgramSyncSnapshot fromVerifier = BProgramSyncSnapshotCloner.clone(fromRun);
        assertSmall("verifier, one step", sut, fromVerifier, baseline);
        fromVerifier = BProgramSyncSnapshotCloner.clone(advance(fromVerifier));
        assertSmall("verifier, two steps", sut, fromVerifier, baseline);
    }

    @Test
    public void changedGlobalBeforeManyFunctionsIsSmall() throws Exception {
        StringBuilder source = new StringBuilder("var first = 1; var list = [];\n");
        for (int i = 0; i < 300; i++) {
            source.append("function lib").append(i).append("(a){ return a + ").append(i).append("; }\n");
        }
        source.append("bp.registerBThread('changer', function(){\n" +
                      "  first = {text: 'changed'}; list.push('x'); added = 0.5;\n" +
                      "  bp.sync({request: bp.Event(first.text)});\n" +
                      "});");
        BProgram bprog = new StringBProgram(source.toString());
        BProgramSyncSnapshot seed = bprog.setup();
        BProgramIO sut = new BProgramIO(bprog);
        SerializationBaseline baseline = sut.captureBaseline();

        BProgramSyncSnapshot changed = seed.start(exSvc, PASSTHROUGH);
        assertSmall("normal run", sut, changed, baseline);
        assertSmall("verifier", sut, BProgramSyncSnapshotCloner.clone(changed), baseline);
    }

    private static void assertSmall(String title, BProgramIO io, BProgramSyncSnapshot snapshot, SerializationBaseline baseline) throws Exception {
        int full = io.serialize(snapshot).length;
        byte[] saved = io.serialize(snapshot, baseline);
        assertEquals(title, snapshot, io.deserialize(saved, baseline));
        assertTrue(title + ": " + saved.length + " of " + full + " bytes", saved.length < full / 10);
    }

    @Test
    public void otherBaselineIsRejected() throws Exception {
        BProgram bprog = new StringBProgram(COUNTER);
        BProgramSyncSnapshot seed = bprog.setup();
        BProgramIO sut = new BProgramIO(bprog);
        SerializationBaseline baseline = sut.captureBaseline();
        bprog.putInGlobalScope("g", 17);
        SerializationBaseline other = sut.captureBaseline();

        byte[] saved = sut.serialize(seed, baseline);
        try {
            sut.deserialize(saved, other);
            fail("Data was read using another baseline");
        } catch (IllegalArgumentException expected) {
            assertTrue(expected.getMessage(), expected.getMessage().contains("baseline"));
        }
    }

    @Test
    public void damagedDataIsRejected() throws Exception {
        BProgram bprog = new StringBProgram(COUNTER);
        BProgramSyncSnapshot seed = bprog.setup();
        BProgramIO sut = new BProgramIO(bprog);
        SerializationBaseline baseline = sut.captureBaseline();
        byte[] saved = sut.serialize(seed, baseline);

        for (int i = FINGERPRINT_END; i < saved.length; i++) {
            byte[] damaged = saved.clone();
            damaged[i] ^= 0x55;
            assertCorrupt("Changed byte " + i, () -> sut.deserialize(damaged, baseline));
        }
        for (int length = 0; length < saved.length; length++) {
            byte[] damaged = Arrays.copyOf(saved, length);
            assertCorrupt("Cut to " + length, () -> sut.deserialize(damaged, baseline));
        }
        // data that was saved without a baseline
        byte[] plain = sut.serialize(seed);
        assertCorrupt("No baseline", () -> sut.deserialize(plain, baseline));
    }

    @Test
    public void unknownVersionIsRejected() throws Exception {
        BProgram bprog = new StringBProgram(COUNTER);
        BProgramSyncSnapshot seed = bprog.setup();
        BProgramIO sut = new BProgramIO(bprog);
        SerializationBaseline baseline = sut.captureBaseline();

        byte[] saved = sut.serialize(seed, baseline);
        saved[4]++;
        assertCorrupt("Version of saved data", () -> sut.deserialize(saved, baseline));

        byte[] baselineBytes = baseline.toBytes();
        baselineBytes[4]++;
        assertCorrupt("Version of baseline", () -> SerializationBaseline.fromBytes(baselineBytes));
    }

    @Test
    public void damagedBaselineIsRejected() throws Exception {
        BProgram bprog = new StringBProgram(COUNTER);
        bprog.setup();
        byte[] bytes = new BProgramIO(bprog).captureBaseline().toBytes();

        for (int i = 0; i < bytes.length; i++) {
            byte[] damaged = bytes.clone();
            damaged[i] ^= 0x55;
            assertCorrupt("Changed byte " + i, () -> SerializationBaseline.fromBytes(damaged));
        }
        for (int length = 0; length < bytes.length; length++) {
            byte[] damaged = Arrays.copyOf(bytes, length);
            assertCorrupt("Cut to " + length, () -> SerializationBaseline.fromBytes(damaged));
        }
    }

    @Test(expected = IllegalStateException.class)
    public void captureBeforeSetupIsRejected() throws Exception {
        new BProgramIO(new StringBProgram(COUNTER)).captureBaseline();
    }

    private interface Reading {
        Object read() throws IOException, ClassNotFoundException;
    }

    private static void assertCorrupt(String title, Reading reading) throws Exception {
        try {
            reading.read();
        } catch (StreamCorruptedException expected) {
            return;
        }
        fail(title + ": damaged data was accepted");
    }
}

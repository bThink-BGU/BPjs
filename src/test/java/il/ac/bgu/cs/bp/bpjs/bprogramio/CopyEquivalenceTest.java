package il.ac.bgu.cs.bp.bpjs.bprogramio;

import il.ac.bgu.cs.bp.bpjs.model.BEvent;
import il.ac.bgu.cs.bp.bpjs.model.BProgram;
import il.ac.bgu.cs.bp.bpjs.model.BProgramSyncSnapshot;
import il.ac.bgu.cs.bp.bpjs.model.BThreadSyncSnapshot;
import il.ac.bgu.cs.bp.bpjs.model.StringBProgram;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Set;
import java.util.TreeSet;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import org.junit.After;
import org.junit.Before;
import org.junit.Test;
import org.mozilla.javascript.JSDescriptor;
import org.mozilla.javascript.JSFunction;
import org.mozilla.javascript.Scriptable;

import static il.ac.bgu.cs.bp.bpjs.model.StorageModificationStrategy.PASSTHROUGH;
import static java.util.Collections.emptySet;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNotSame;
import static org.junit.Assert.assertSame;
import static org.junit.Assert.assertTrue;

/**
 * Validates that all the ways of copying a snapshot keep its behavior.
 */
public class CopyEquivalenceTest {

    private interface Copier {
        BProgramSyncSnapshot copy(BProgramSyncSnapshot source) throws Exception;
    }

    private ExecutorService exSvc;

    @Before
    public void setUp() {
        exSvc = Executors.newFixedThreadPool(2);
    }

    @After
    public void tearDown() {
        exSvc.shutdownNow();
    }

    /** Copies without sharing code and without a baseline. */
    private static BProgramSyncSnapshot plainCopy(BProgramSyncSnapshot source) throws Exception {
        BProgramIO io = new BProgramIO(source.getBProgram());
        return io.deserialize(io.serialize(source));
    }

    /**
     * Goes over all possible event orders, copying the snapshot before each
     * event, as the verifier does.
     */
    private Set<String> tracesOf(String source, boolean useBaseline, Copier copier) throws Exception {
        BProgram bprog = new StringBProgram(source);
        BProgramSyncSnapshot seed = bprog.setup();
        Copier actualCopier = copier;
        if (useBaseline) {
            SerializationBaseline baseline = new BProgramIO(bprog).captureBaseline();
            actualCopier = s -> {
                BProgramIO io = new BProgramIO(bprog);
                return io.deserialize(io.serialize(s, baseline), baseline);
            };
        }
        Set<String> traces = new TreeSet<>();
        explore(seed.start(exSvc, PASSTHROUGH), actualCopier, new ArrayList<>(), traces);
        return traces;
    }

    private void explore(BProgramSyncSnapshot state, Copier copier, List<String> path, Set<String> traces) throws Exception {
        Set<BEvent> events = state.getBProgram().getEventSelectionStrategy().selectableEvents(state);
        if (events.isEmpty()) {
            traces.add(String.join(" ", path));
            return;
        }
        for (BEvent event : events) {
            path.add(event.getName());
            explore(copier.copy(state).triggerEvent(event, exSvc, emptySet(), PASSTHROUGH), copier, path, traces);
            path.remove(path.size() - 1);
        }
    }

    private Set<String> assertSameTraces(String source) throws Exception {
        Set<String> expected = tracesOf(source, false, CopyEquivalenceTest::plainCopy);
        assertEquals("Copies that share code", expected, tracesOf(source, false, BProgramSyncSnapshotCloner::clone));
        assertEquals("Copies using a baseline", expected, tracesOf(source, true, null));
        return expected;
    }

    private static Set<String> setOf(String... traces) {
        return new TreeSet<>(Arrays.asList(traces));
    }

    @Test
    public void globalsNeverChange() throws Exception {
        assertEquals(setOf("a1 b1", "b1 a1"), assertSameTraces(
            "const names = {a: 'a', b: 'b'}; function name(k) { return names[k] + 1; }\n" +
            "bp.registerBThread('A', function(){ bp.sync({request: bp.Event(name('a'))}); });\n" +
            "bp.registerBThread('B', function(){ bp.sync({request: bp.Event(name('b'))}); });"));
    }

    @Test
    public void oneBThreadChangesAGlobal() throws Exception {
        assertEquals(setOf("other set1 set2", "set1 other set2", "set1 set2 other"), assertSameTraces(
            "var g = 0;\n" +
            "bp.registerBThread('changer', function(){\n" +
            "  for (let i = 0; i < 2; i++) { g = g + 1; bp.sync({request: bp.Event('set' + g)}); }\n" +
            "});\n" +
            "bp.registerBThread('other', function(){ bp.sync({request: bp.Event('other')}); });"));
    }

    @Test
    public void twoBThreadsAddToOneCounter() throws Exception {
        assertEquals(setOf("A A1 A A2 B B3", "A A1 B B2 A A3", "B B1 A A2 A A3"), assertSameTraces(
            "var n = 0;\n" +
            "function add(name, times) {\n" +
            "  bp.registerBThread(name, function(){\n" +
            "    for (let i = 0; i < times; i++) {\n" +
            "      bp.sync({request: bp.Event(name)});\n" +
            "      n = n + 1;\n" +
            "      let result = bp.Event(name + n);\n" +
            "      bp.sync({request: result, block: bp.EventSet('not mine', e => e.name !== result.name)});\n" +
            "    }\n" +
            "  });\n" +
            "}\n" +
            "add('A', 2); add('B', 1);"));
    }

    @Test
    public void bthreadPushesToAGlobalArray() throws Exception {
        assertEquals(setOf("go other x", "go x other", "other go x"), assertSameTraces(
            "var arr = [];\n" +
            "bp.registerBThread('pusher', function(){\n" +
            "  bp.sync({request: bp.Event('go')});\n" +
            "  arr.push('x');\n" +
            "  bp.sync({request: bp.Event(arr.join(','))});\n" +
            "});\n" +
            "bp.registerBThread('other', function(){ bp.sync({request: bp.Event('other')}); });"));
    }

    @Test
    public void localVariablePointsIntoAGlobalObject() throws Exception {
        assertEquals(setOf("change other v7", "change v7 other", "other change v7"), assertSameTraces(
            "var root = {inner: {value: 1}};\n" +
            "bp.registerBThread('changer', function(){\n" +
            "  let local = root.inner;\n" +
            "  bp.sync({request: bp.Event('change')});\n" +
            "  local.value = 7;\n" +
            "  bp.sync({request: bp.Event('v' + root.inner.value)});\n" +
            "});\n" +
            "bp.registerBThread('other', function(){ bp.sync({request: bp.Event('other')}); });"));
    }

    @Test
    public void bthreadAddsAGlobal() throws Exception {
        assertEquals(setOf("before other valueX", "before valueX other", "other before valueX"), assertSameTraces(
            "bp.registerBThread('adder', function(){\n" +
            "  bp.sync({request: bp.Event('before')});\n" +
            "  added = {text: 'valueX'};\n" +
            "  bp.sync({request: bp.Event(added.text)});\n" +
            "});\n" +
            "bp.registerBThread('other', function(){ bp.sync({request: bp.Event('other')}); });"));
    }

    @Test
    public void storeIsUsed() throws Exception {
        assertEquals(setOf("other put got5", "put got5 other", "put other got5"), assertSameTraces(
            "bp.registerBThread('storer', function(){\n" +
            "  bp.sync({request: bp.Event('put')});\n" +
            "  bp.store.put('k', 5);\n" +
            "  bp.sync({request: bp.Event('got' + bp.store.get('k'))});\n" +
            "});\n" +
            "bp.registerBThread('other', function(){ bp.sync({request: bp.Event('other')}); });"));
    }

    @Test
    public void bthreadForks() throws Exception {
        assertEquals(setOf("start child2 parent1", "start parent1 child2"), assertSameTraces(
            "function add(a, b) { return a + b; }\n" +
            "bp.registerBThread('source', function(){\n" +
            "  let n = 0;\n" +
            "  bp.sync({request: bp.Event('start')});\n" +
            "  let isChild = bp.fork();\n" +
            "  n = add(n, isChild ? 2 : 1);\n" +
            "  bp.sync({request: bp.Event((isChild ? 'child' : 'parent') + n)});\n" +
            "});"));
    }

    @Test
    public void taggedTemplateIsUsed() throws Exception {
        assertEquals(setOf("a1b/a%b other a2b/a%b/true", "a1b/a%b a2b/a%b/true other", "other a1b/a%b a2b/a%b/true"), assertSameTraces(
            "function tag(strings, value) { last = strings; return strings[0] + value + strings[1] + '/' + strings.join('%'); }\n" +
            "function label(i) { return tag`a${i}b`; }\n" +
            "bp.registerBThread('tagger', function(){\n" +
            "  let first = label(1);\n" +
            "  let firstStrings = last;\n" +
            "  bp.sync({request: bp.Event(first)});\n" +
            "  let second = label(2);\n" +
            "  bp.sync({request: bp.Event(second + '/' + (firstStrings === last))});\n" +
            "});\n" +
            "bp.registerBThread('other', function(){ bp.sync({request: bp.Event('other')}); });"));
    }

    private static final String WITH_FUNCTION =
        "function shared(x) { return x; }\n" +
        "bp.registerBThread('A', function(){ bp.sync({request: bp.Event('a')}); });";

    private static JSDescriptor<?> codeOfShared(BProgramSyncSnapshot snapshot) {
        BThreadSyncSnapshot bthread = snapshot.getBThreadSnapshots().iterator().next();
        Scriptable scope = bthread.getScope();
        while (scope.getParentScope() != null) {
            scope = scope.getParentScope();
        }
        return ((JSFunction) scope.get("shared", scope)).getDescriptor();
    }

    @Test
    public void copiesShareFunctionCode() throws Exception {
        BProgramSyncSnapshot source = new StringBProgram(WITH_FUNCTION).setup().start(exSvc, PASSTHROUGH);

        BProgramSyncSnapshot copy = BProgramSyncSnapshotCloner.clone(source);
        assertSame(codeOfShared(source), codeOfShared(copy));
        assertSame(codeOfShared(source), codeOfShared(BProgramSyncSnapshotCloner.clone(copy)));
        assertEquals(source, copy);
    }

    @Test
    public void savedBytesContainTheCode() throws Exception {
        BProgramSyncSnapshot source = new StringBProgram(WITH_FUNCTION).setup().start(exSvc, PASSTHROUGH);
        assertNotSame(codeOfShared(source), codeOfShared(plainCopy(source)));
        assertEquals(source, plainCopy(source));
    }

    @Test
    public void forkedBThreadIsRestoredUsingABaseline() throws Exception {
        BProgram bprog = new StringBProgram(
            "var g = 'original';\n" +
            "bp.registerBThread('source', function(){\n" +
            "  let isChild = bp.fork();\n" +
            "  if (isChild) { g = 'child'; }\n" +
            "  bp.sync({waitFor: bp.Event('never'), request: bp.Event(isChild ? 'c' : 'p')});\n" +
            "  bp.sync({request: bp.Event((isChild ? 'c' : 'p') + '-' + g)});\n" +
            "});");
        BProgramSyncSnapshot seed = bprog.setup();
        BProgramIO io = new BProgramIO(bprog);
        SerializationBaseline baseline = io.captureBaseline();
        BProgramSyncSnapshot source = seed.start(exSvc, PASSTHROUGH);
        assertEquals(2, source.getBThreadSnapshots().size());

        Set<String> expected = new TreeSet<>();
        explore(plainCopy(source), CopyEquivalenceTest::plainCopy, new ArrayList<>(), expected);
        Set<String> actual = new TreeSet<>();
        explore(io.deserialize(io.serialize(source, baseline), baseline), CopyEquivalenceTest::plainCopy, new ArrayList<>(), actual);

        assertEquals(expected, actual);
        assertTrue(expected.toString(), expected.stream().allMatch(t -> t.contains("c-child")));
    }

    @Test(expected = IllegalStateException.class)
    public void copyOnlyIoCannotCaptureABaseline() throws Exception {
        BProgram bprog = new StringBProgram(WITH_FUNCTION);
        bprog.setup();
        BProgramIO.forCopying(bprog).captureBaseline();
    }

    @Test(expected = IllegalStateException.class)
    public void copyOnlyIoCannotSaveUsingABaseline() throws Exception {
        BProgram bprog = new StringBProgram(WITH_FUNCTION);
        BProgramSyncSnapshot seed = bprog.setup();
        BProgramIO.forCopying(bprog).serialize(seed, new BProgramIO(bprog).captureBaseline());
    }
}

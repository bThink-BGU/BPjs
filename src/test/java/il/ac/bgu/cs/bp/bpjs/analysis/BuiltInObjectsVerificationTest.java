package il.ac.bgu.cs.bp.bpjs.analysis;

import il.ac.bgu.cs.bp.bpjs.model.StringBProgram;
import org.junit.Test;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

/** Verification of b-threads that keep their state in built-in JavaScript objects. */
public class BuiltInObjectsVerificationTest {

    /**
     * Verifies a b-thread that counts to 4 using only {@code v}, and fails there.
     * There are 4 states before the failure, if none of them is taken for another.
     */
    private static void assertCounts(String init, String increment, String value) throws Exception {
        for (boolean global : new boolean[]{false, true}) {
            String declaration = "var v = " + init + ";\n";
            VerificationResult res = verify( (global ? declaration : "")
                + "bp.registerBThread('counter', function () {\n" + (global ? "" : declaration)
                + "  while (true) {\n"
                + "    bp.sync({request: bp.Event('step')});\n"
                + "    " + increment + ";\n"
                + "    bp.ASSERT(" + value + " !== 4, 'reached 4');\n"
                + "  }\n"
                + "});");
            String title = init + (global ? " (global)" : " (local)");
            assertTrue(title, res.isViolationFound());
            assertTrue(title, res.getViolation().get().describe().contains("reached 4"));
            assertEquals(title, 4, res.getViolation().get().getCounterExampleTrace().getStateCount() - 1);
        }
    }

    private static VerificationResult verify(String source) throws Exception {
        DfsBProgramVerifier vfr = new DfsBProgramVerifier();
        vfr.setMaxTraceLength(40);
        return vfr.verify(new StringBProgram(source));
    }

    @Test
    public void setItems() throws Exception {
        assertCounts("new Set()", "v.add(v.size)", "v.size");
    }

    @Test
    public void mapKeys() throws Exception {
        assertCounts("new Map()", "v.set(v.size, 'x')", "v.size");
    }

    @Test
    public void mapValues() throws Exception {
        assertCounts("new Map([['k', 0]])", "v.set('k', v.get('k') + 1)", "v.get('k')");
    }

    @Test
    public void date() throws Exception {
        assertCounts("new Date(0)", "v.setTime(v.getTime() + 1)", "v.getTime()");
    }

    @Test
    public void typedArray() throws Exception {
        assertCounts("new Uint8Array(2)", "v[1] = v[1] + 1", "v[1]");
    }

    @Test
    public void numberObject() throws Exception {
        assertCounts("new Number(0)", "v = new Number(v + 1)", "v.valueOf()");
    }

    @Test
    public void stringObject() throws Exception {
        assertCounts("new String('')", "v = new String(v + 'x')", "v.length");
    }

    @Test
    public void nestedSet() throws Exception {
        assertCounts("{m: new Map([['s', new Set()]])}", "v.m.get('s').add(v.m.get('s').size)", "v.m.get('s').size");
    }

    @Test
    public void setCapturedByFunction() throws Exception {
        assertCounts("(function () { var s = new Set(); return function () { return s; }; })()",
                     "v().add(v().size)", "v().size");
    }

    @Test
    public void setsInThreadDataAndStore() throws Exception {
        for (String place : new String[]{"bp.thread.data = V", "bp.store.put('k', V)"}) {
            VerificationResult res = verify(
                "bp.registerBThread('t', function () {\n"
              + "  function save(n) { " + place.replace("V", "new Set([n])") + "; }\n"
              + "  function load() { return Array.from(bp.thread.data || bp.store.get('k'))[0]; }\n"
              + "  save(0);\n"
              + "  while (true) { bp.sync({request: bp.Event('step')}); save(load() + 1); bp.ASSERT(load() !== 4, 'reached 4'); }\n"
              + "});");
            assertTrue(place, res.isViolationFound());
        }
    }

    /** See issue #251. */
    @Test
    public void numberCapturedByFunction() throws Exception {
        assertCounts("(function () { var n = 0; return {inc: function () { n++; }, get: function () { return n; }}; })()",
                     "v.inc()", "v.get()");
    }

    @Test
    public void repeatedContentsAreVisitedOnce() throws Exception {
        VerificationResult res = verify(
            "bp.registerBThread('t', function () {\n"
          + "  var s = new Set(), m = new Map(), d = new Date(0), i = 0;\n"
          + "  while (true) {\n"
          + "    i = (i + 1) % 3;\n"
          + "    s.clear(); s.add(i); m.set('k', {n: i}); d.setTime(i);\n"
          + "    bp.sync({request: bp.Event('step')});\n"
          + "  }\n"
          + "});");
        assertFalse(res.isViolationFound());
        assertEquals(3, res.getScannedStatesCount());
    }

    /** The set is read before the sync, so states are captured in the middle of an expression. */
    @Test
    public void setsFilledInDifferentOrdersAreVisitedOnce() throws Exception {
        VerificationResult res = verify(
            "bp.registerBThread('t', function () {\n"
          + "  var s = new Set();\n"
          + "  while (s.size < 3) {\n"
          + "    var options = [0, 1, 2].filter(i => !s.has(i)).map(i => bp.Event('e' + i, {i: i}));\n"
          + "    s.add(bp.sync({request: options}).data.i);\n"
          + "  }\n"
          + "});");
        assertEquals("One state for each subset", 8, res.getScannedStatesCount());
    }

    /** Rhino may store 0 as an integer at first, and as a double later. */
    @Test
    public void equalNumbersAreVisitedOnce() throws Exception {
        VerificationResult res = verify(
            "bp.registerBThread('t', function () {\n"
          + "  var i = 0;\n"
          + "  while (true) { bp.sync({request: bp.Event('step')}); i = (i + 1) % 3; }\n"
          + "});");
        assertEquals(3, res.getScannedStatesCount());
    }

    @Test
    public void objectsSurviveCopying() throws Exception {
        VerificationResult res = verify(
            "bp.registerBThread('t', function () {\n"
          + "  var m = new Map([['k', 1]]), s = new Set([1]), u = new Uint8Array([1, 2]);\n"
          + "  var b = new Boolean(false), a = new ArrayBuffer(3), d = new Date(7), n = new Number(7), str = new String('ab');\n"
          + "  for (var i = 0; i < 3; i++) { bp.sync({request: bp.Event('step')}); }\n"
          + "  bp.ASSERT(m.size === 1 && m.get('k') === 1 && m instanceof Map, 'Map');\n"
          + "  bp.ASSERT(s.size === 1 && s.has(1) && s instanceof Set, 'Set');\n"
          + "  bp.ASSERT(u.length === 2 && u[1] === 2 && u instanceof Uint8Array, 'Uint8Array');\n"
          + "  bp.ASSERT(b.valueOf() === false && b instanceof Boolean, 'Boolean');\n"
          + "  bp.ASSERT(a.byteLength === 3 && a instanceof ArrayBuffer, 'ArrayBuffer');\n"
          + "  bp.ASSERT(d.getTime() === 7 && d instanceof Date, 'Date');\n"
          + "  bp.ASSERT(n.valueOf() === 7 && n instanceof Number, 'Number');\n"
          + "  bp.ASSERT(str.length === 2 && str[1] === 'b' && str instanceof String, 'String');\n"
          + "});");
        assertEquals("", res.getViolation().map(v -> v.describe()).orElse(""));
    }

    @Test
    public void copiedSetKeepsReferencesAndOrder() throws Exception {
        VerificationResult res = verify(
            "bp.registerBThread('t', function () {\n"
          + "  var s = new Set(['z', 'a', undefined, 2]), same = s, holder = {set: s};\n"
          + "  s.add(holder); s.extra = 'extra';\n"
          + "  bp.sync({request: bp.Event('step')});\n"
          + "  var items = []; s.forEach(function (v) { items.push(typeof v); });\n"
          + "  bp.ASSERT(items.join() === 'string,string,undefined,number,object', items.join());\n"
          + "  bp.ASSERT(same === s && holder.set === s && s.has(holder), 'references');\n"
          + "  bp.ASSERT(s.extra === 'extra', 'own property');\n"
          + "});");
        assertEquals("", res.getViolation().map(v -> v.describe()).orElse(""));
    }

    @Test
    public void copiedMapKeepsReferencesAndOrder() throws Exception {
        VerificationResult res = verify(
            "bp.registerBThread('t', function () {\n"
          + "  var m = new Map([['z', 1], ['a', undefined], [2, 'two']]), same = m, holder = {map: m};\n"
          + "  m.set('holder', holder); m.set(holder, 'by object'); m.extra = 'extra';\n"
          + "  bp.sync({request: bp.Event('step')});\n"
          + "  var keys = []; m.forEach(function (v, k) { keys.push(typeof k === 'object' ? 'object' : k); });\n"
          + "  bp.ASSERT(keys.join() === 'z,a,2,holder,object', keys.join());\n"
          + "  bp.ASSERT(same === m && holder.map === m && m.get('holder') === holder, 'references');\n"
          + "  bp.ASSERT(m.get(holder) === 'by object' && m.has('a') && m.get('a') === undefined, 'values');\n"
          + "  bp.ASSERT(m.extra === 'extra', 'own property');\n"
          + "});");
        assertEquals("", res.getViolation().map(v -> v.describe()).orElse(""));
    }

    @Test
    public void builtInFunctionsAreNotCopied() throws Exception {
        VerificationResult res = new DfsBProgramVerifier().verify(new StringBProgram(
            "bp.registerBThread('t', function () { let fs = [Math.max, [].map, parseInt, Object.keys, arguments[Symbol.iterator]];"
            + "  bp.sync({request: bp.Event('e')});"
            + "  [Math.max, [].map, parseInt, Object.keys, [].values].forEach((f, i) => bp.ASSERT(f === fs[i], 'changed: ' + i)); });"));
        assertFalse(res.getViolation().map(Object::toString).orElse(""), res.isViolationFound());
    }

    /** The first reference is copied before the second one is created. */
    @Test
    public void referencesToBuiltInFunctionsDoNotAddStates() throws Exception {
        for (String f : new String[]{"arguments", "Math.max", "[].map"}) {
            DfsBProgramVerifier vfr = new DfsBProgramVerifier();
            vfr.setMaxTraceLength(20);
            VerificationResult res = vfr.verify(new StringBProgram(
                "function f() { let x = " + f + "; bp.sync({request: bp.Event('e')}); return x; }"
                + "bp.registerBThread('t', function () { let y = " + f + "; while (true) f(); });"));
            assertEquals(f, 1, res.getScannedStatesCount());
        }
    }

    /** A Java object that does not override {@code equals}. */
    public static class Counter implements java.io.Serializable {
        private final java.util.Map<String, Integer> values = new java.util.HashMap<>();
        private Counter self = this;
        private transient Object cache = new Object();

        public int get() {
            return values.getOrDefault("n", 0);
        }

        public void increment() {
            values.put("n", get() + 1);
        }
    }

    @Test
    public void javaObjectsAreComparedByContents() throws Exception {
        String[] steps = {"", "if (c.get() < 3) c.increment();", "c.increment(); bp.ASSERT(c.get() !== 4, 'reached 4');"};
        int[] states = {1, 4};
        for (int i = 0; i < steps.length; i++) {
            StringBProgram bprog = new StringBProgram(
                "bp.registerBThread('t', function () { while (true) { bp.sync({request: bp.Event('step')}); " + steps[i] + " } });");
            bprog.putInGlobalScope("c", new Counter());
            DfsBProgramVerifier vfr = new DfsBProgramVerifier();
            vfr.setMaxTraceLength(40);
            VerificationResult res = vfr.verify(bprog);
            assertEquals(steps[i], i == 2, res.isViolationFound());
            if (i < 2) assertEquals(steps[i], states[i], res.getScannedStatesCount());
        }
    }
}
package il.ac.bgu.cs.bp.bpjs.model;

import il.ac.bgu.cs.bp.bpjs.BPjs;
import il.ac.bgu.cs.bp.bpjs.bprogramio.BProgramSyncSnapshotCloner;
import il.ac.bgu.cs.bp.bpjs.internal.StructuralHash;
import java.io.Serializable;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.concurrent.ExecutorService;
import org.junit.Test;
import org.mozilla.javascript.Context;

import static il.ac.bgu.cs.bp.bpjs.model.StorageModificationStrategy.PASSTHROUGH;
import static org.junit.Assert.assertEquals;

/** Equality of b-threads that differ only in the contents of built-in objects. */
public class BThreadSyncSnapshotContentsTest {

    private static final String LIST = "Packages." + Holder.class.getCanonicalName() + ".ofList";
    private static final String SET = "Packages." + Holder.class.getCanonicalName() + ".ofSet";

    /** A Java object that keeps a collection. */
    public static class Holder implements Serializable {
        private final Object contents;

        private Holder(Object someContents) {
            contents = someContents;
        }

        public static Holder ofList(List<?> items) {
            return new Holder(new ArrayList<>(items));
        }

        public static Holder ofSet(List<?> items) {
            return new Holder(new HashSet<>(items));
        }
    }

    private static void assertEquality(boolean expected, String v1, String v2) throws Exception {
        String src = "var count = 0;\n"
            + "var g = {n: 1};\n"
            + "function withSymbol(n) { var o = {}; o[Symbol.iterator] = n; return o; }\n"
            + "function hold(v) { bp.registerBThread('t' + (count++), function () { bp.sync({request: bp.Event('x')}); v; }); }\n"
            + "hold(" + v1 + "); hold(" + v2 + ");";
        ExecutorService exSvc = BPjs.getExecutorServiceMaker().borrowWithName("BThreadSyncSnapshotContentsTest");
        try {
            BProgramSyncSnapshot live = new StringBProgram(src).setup().start(exSvc, PASSTHROUGH);
            for (BProgramSyncSnapshot state : List.of(live, BProgramSyncSnapshotCloner.clone(live))) {
                List<BThreadSyncSnapshot> pair = new ArrayList<>(state.getBThreadSnapshots());
                assertEquals(2, pair.size());
                pair.forEach( bt -> bt.setName("t") );
                String title = v1 + " and " + v2 + (state == live ? "" : ", copied");
                assertEquals(title, expected, pair.get(0).equals(pair.get(1)));
                assertEquals(title, expected, pair.get(1).equals(pair.get(0)));
                if (expected) {
                    assertEquals(title, pair.get(0).hashCode(), pair.get(1).hashCode());
                    assertEquals(title, hash(pair.get(0)), hash(pair.get(1)));
                }
            }
        } finally {
            BPjs.getExecutorServiceMaker().returnService(exSvc);
        }
    }

    private static long hash(BThreadSyncSnapshot bt) {
        try (Context cx = BPjs.enterRhinoContext()) {
            return StructuralHash.of(bt.getContinuation());
        }
    }

    @Test
    public void sameContentsAreEqual() throws Exception {
        for (String v : new String[]{
                "new Set([1, 'a', undefined, null, NaN])", "new Set([{n: 1}, {n: 2}])", "new Set([new Set([1])])",
                "new Map([['k', {n: 1}], [1, new Set([2])]])", "new Map([[{n: 1}, 'a'], [{n: 2}, 'b']])",
                "new Date(5)", "new Date(NaN)", "new Uint8Array([1, 2])", "new Float64Array([0.5])", "new ArrayBuffer(3)",
                "new Number(5)", "new String('ab')", "new Boolean(true)", "/a+/g", "Symbol('s')", "[1, 2].map(x => x)",
                "bp.Event('e', {n: 1})", "(x => () => x)(5)", "Math.max", "withSymbol(1)", "BigInt('9007199254740993')",
                LIST + "([1, {n: 1}])", SET + "(['a', {n: 1}])",
                "new java.util.ArrayList([1, {n: 1}])", "new java.util.HashMap({k: {n: 1}})", "java.util.List.of(1, 2).toArray()",
                "java.lang.Long.valueOf('9007199254740993')",
                "(function () { var m = new Map(); m.set('self', m); return m; })()" }) {
            assertEquality(true, v, v);
        }
    }

    @Test
    public void differentContentsAreUnequal() throws Exception {
        String[][] pairs = {
            {"new Set([1])", "new Set([2])"}, {"new Set([1])", "new Set([1, 2])"}, {"new Set([1])", "new Set(['1'])"},
            {"new Set([{n: 1}])", "new Set([{n: 2}])"}, {"new Set([undefined])", "new Set(['undefined'])"},
            {"new Map([['k', 1]])", "new Map([['k', 2]])"}, {"new Map([['k', 1]])", "new Map([['j', 1]])"},
            {"new Map([[{n: 1}, 1], [{n: 2}, 2]])", "new Map([[{n: 1}, 2], [{n: 2}, 1]])"},
            {"new Date(5)", "new Date(6)"}, {"new Uint8Array([1, 2])", "new Uint8Array([1, 3])"},
            {"new Uint8Array([1, 2]).subarray(0, 1)", "new Uint8Array([1, 2]).subarray(1, 2)"},
            {"new ArrayBuffer(3)", "new ArrayBuffer(4)"}, {"new Number(5)", "new Number(6)"},
            {"new String('ab')", "new String('cd')"}, {"new Boolean(true)", "new Boolean(false)"},
            {"(x => () => x)(5)", "(x => () => x)(6)"}, {"Math.max", "Math.min"}, {"parseInt", "parseFloat"},
            {"withSymbol(1)", "withSymbol(2)"}, {"{n: 1}", "{n: 1, m: 1}"},
            {"Object.create({n: 1})", "Object.create({n: 2})"}, {"Object.assign([1], {n: 1})", "Object.assign([1], {n: 2})"}, {"1", "'1'"}, {"0", "-0"},
            {"(function (a) { return a; }).bind(null, 1)", "(function (a) { return a; }).bind(null, 2)"},
            {"(function (a) { return a; }).bind(null, 1)", "(function (a) { return a; }).bind(null, 1, 2)"},
            {LIST + "([{n: 1}])", LIST + "([{n: 2}])"},
            {LIST + "([1])", LIST + "([1, 2])"},
            {SET + "([{n: 1}])", SET + "([{n: 2}])"},
            {SET + "(['a'])", LIST + "(['a'])"},
            {"new java.util.ArrayList([{n: 1}])", "new java.util.ArrayList([{n: 2}])"},
            {"new java.util.ArrayList([1])", "new java.util.ArrayList([1, 2])"},
            {"new java.util.HashMap({k: {n: 1}})", "new java.util.HashMap({k: {n: 2}})"},
            {"new java.util.HashMap({k: 1})", "new java.util.HashMap({j: 1})"},
            {"java.util.List.of(1, 2).toArray()", "java.util.List.of(1, 3).toArray()"},
            // these are the same when converted to double
            {"BigInt('9007199254740993')", "BigInt('9007199254740992')"},
            {"java.lang.Long.valueOf('9007199254740993')", "java.lang.Long.valueOf('9007199254740992')"},
            {"(x => () => x)((function (a) { return a; }).bind(null, 1))", "(x => () => x)((function (a) { return a; }).bind(null, 2))"} };
        for (String[] p : pairs) {
            assertEquality(false, p[0], p[1]);
        }
    }

    @Test
    public void statesEqualTheirCopies() throws Exception {
        ExecutorService exSvc = BPjs.getExecutorServiceMaker().borrowWithName("BThreadSyncSnapshotContentsTest");
        try {
            for (String v : new String[]{"bp", "bp.eventSets.all", "bp.store", "bp.EventSet('es', e => true)",
                    "bp.Event('e', {n: 1})", "/a+/g", "new Map([[1, {}]])", "new Set([{}])", "new Date(5)", "x => x",
                    "new String('ab')", "new String('')", "new Number(5)", "new Boolean(true)", "new Uint8Array([1, 2])",
                    "new DataView(new ArrayBuffer(3))", "Symbol('s')", "[1, , 'a']", "Object.freeze({n: 1})",
                    "(function () { return arguments; })(1, 2)", "(function () {}).bind(null, 1)",
                    "java.lang.Integer.valueOf(3)", "Math", "JSON", "BigInt(5)",
                    LIST + "([1, {}])", SET + "(['a', {}])",
                    "new java.util.ArrayList([1, {}])", "new java.util.HashMap({k: {}})", "java.util.List.of(1, 2).toArray()"}) {
                BProgramSyncSnapshot state = new StringBProgram(
                    "const g = " + v + "; bp.registerBThread('t', function () { bp.sync({request: bp.Event('x')}); });"
                ).setup().start(exSvc, PASSTHROUGH);
                assertEquals(v, state, BProgramSyncSnapshotCloner.clone(state));
            }
        } finally {
            BPjs.getExecutorServiceMaker().returnService(exSvc);
        }
    }

    /** These b-threads differ only in their changes to the store, until the changes are applied. */
    @Test
    public void bthreadsThatBecomeEqualAreMerged() throws Exception {
        ExecutorService exSvc = BPjs.getExecutorServiceMaker().borrowWithName("BThreadSyncSnapshotContentsTest");
        try {
            BProgramSyncSnapshot state = new StringBProgram(
                "['a', 'b'].forEach(k => bp.registerBThread('t', function () {"
                + "  bp.store.put(k, 1); k = 0; bp.sync({request: bp.Event('x')}); }));"
            ).setup().start(exSvc, PASSTHROUGH);
            assertEquals(1, state.getBThreadSnapshots().size());
            assertEquals(state, BProgramSyncSnapshotCloner.clone(state));
            assertEquals(2, state.triggerEvent(new BEvent("x"), exSvc, List.of(), PASSTHROUGH).getDataStore().size());
        } finally {
            BPjs.getExecutorServiceMaker().returnService(exSvc);
        }
    }

    /** As in plain objects, whose property order is not compared either. */
    @Test
    public void insertionOrderIsIgnored() throws Exception {
        assertEquality(true, "new Set(['a', 'b'])", "new Set(['b', 'a'])");
        assertEquality(true, "new Set([{n: 1}, {n: 2}])", "new Set([{n: 2}, {n: 1}])");
        assertEquality(true, "new Map([['a', 1], ['b', 2]])", "new Map([['b', 2], ['a', 1]])");
        assertEquality(true, "{a: 1, b: 2}", "{b: 2, a: 1}");
    }

    @Test
    public void integersEqualDoubles() throws Exception {
        assertEquality(true, "1", "(0.5 + 0.5)");
        assertEquality(true, "{n: 1}", "{n: 0.5 + 0.5}");
    }

    /** Changing {@code v} later affects the global {@code g} in only one of the b-threads. */
    @Test
    public void globalObjectAndItsCopyAreUnequal() throws Exception {
        assertEquality(false, "g", "{n: 1}");
        assertEquality(true, "g", "g");
    }
}

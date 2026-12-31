package il.ac.bgu.cs.bp.bpjs.bprogramio;

import il.ac.bgu.cs.bp.bpjs.BPjs;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.OutputStream;
import java.util.Arrays;
import java.util.HashSet;
import java.util.Set;
import org.mozilla.javascript.Context;
import org.mozilla.javascript.NativeContinuation;
import org.mozilla.javascript.Scriptable;
import org.mozilla.javascript.ScriptableObject;

/**
 * Compares continuations by their serialized forms. Slower than Rhino's structural
 * comparison, but matches states it misses, such as a sync inside a {@code for...in} loop.
 */
public final class ContinuationComparator {

    private final Set<SerializationStubber> stubbers = new HashSet<>();

    private ContinuationComparator() {
        for ( var f : BPjs.getRegisteredStubberFactories() ) {
            stubbers.add( f.build(null) ); // we only write, so no b-program is needed.
        }
    }

    /**
     * @param a a continuation
     * @param b another continuation
     * @return {@code true} iff both continuations have the same serialized form.
     * @throws IOException if a continuation cannot be serialized.
     */
    public static boolean areEqual(NativeContinuation a, NativeContinuation b) throws IOException {
        try (Context cx = BPjs.enterRhinoContext()) {
            ContinuationComparator cmp = new ContinuationComparator();
            // Most unequal pairs differ outside the global scope, which may be large. So
            // leave it out first. A match must be confirmed using the full form, even when
            // both use the same scope: a reference to a global object and a reference to a
            // copy of it differ only there.
            return Arrays.equals( cmp.write(a, globalScopeOf(a)), cmp.write(b, globalScopeOf(b)) )
                && Arrays.equals( cmp.write(a, null), cmp.write(b, null) );
        }
    }

    private static Scriptable globalScopeOf(NativeContinuation c) {
        return ScriptableObject.getTopLevelScope(c);
    }

    /** @param omitted an object to replace with a marker, or {@code null}. */
    private byte[] write(NativeContinuation c, Object omitted) throws IOException {
        ByteArrayOutputStream bytes = new ByteArrayOutputStream();
        try (OmittingStream out = new OmittingStream(bytes, stubbers, omitted)) {
            out.writeObject(c);
        }
        return bytes.toByteArray();
    }

    private static class OmittingStream extends BPJSStubOutputStream {
        private static final String MARKER = "omitted";
        private final Object omitted;

        OmittingStream(OutputStream out, Set<SerializationStubber> stubbers, Object anObject) throws IOException {
            super(out, stubbers);
            omitted = anObject;
        }

        @Override
        protected Object replaceObject(Object obj) throws IOException {
            return (obj != null && obj == omitted) ? MARKER : super.replaceObject(obj);
        }
    }
}

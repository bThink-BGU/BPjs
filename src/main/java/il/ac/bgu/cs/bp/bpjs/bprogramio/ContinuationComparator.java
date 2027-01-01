package il.ac.bgu.cs.bp.bpjs.bprogramio;

import il.ac.bgu.cs.bp.bpjs.BPjs;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.OutputStream;
import java.util.Arrays;
import java.util.HashSet;
import java.util.Set;
import java.util.function.Supplier;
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
    
    private static Supplier<ContinuationComparator> INSTANCE = new Supplier<>(){
        @Override
        public ContinuationComparator get() {
            ContinuationComparator instance = new ContinuationComparator();
            INSTANCE = () -> instance;
            return instance;
        }
    };
    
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
            var cmp = INSTANCE.get();
            // Most unequal pairs differ outside the global scope, which may be large. So
            // leave it out first. A match must be confirmed using the full form, even when
            // both use the same scope: a reference to a global object and a reference to a
            // copy of it differ only there.
            return Arrays.equals( cmp.toArray(a, globalScopeOf(a)), cmp.toArray(b, globalScopeOf(b)) )
                && Arrays.equals( cmp.toArray(a, null), cmp.toArray(b, null) );
        }
    }

    private static Scriptable globalScopeOf(NativeContinuation c) {
        return ScriptableObject.getTopLevelScope(c);
    }

    /** @param omitted an object to replace with a marker, or {@code null}. */
    private byte[] toArray(NativeContinuation c, Object omitted) throws IOException {
        ByteArrayOutputStream bytes = new ByteArrayOutputStream();
        try (OmittingStream out = new OmittingStream(bytes, stubbers, omitted)) {
            out.writeObject(c);
        }
        return bytes.toByteArray();
    }

    private static class OmittingStream extends BPJSStubOutputStream {
        private static final String MARKER = "omitted";
        private final Object toOmit;

        OmittingStream(OutputStream out, Set<SerializationStubber> stubbers, Object anObject) throws IOException {
            super(out, stubbers);
            toOmit = anObject;
        }

        @Override
        protected Object replaceObject(Object obj) throws IOException {
            return (obj == toOmit) ? MARKER : super.replaceObject(obj);
        }
    }
}

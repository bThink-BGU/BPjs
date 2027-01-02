package il.ac.bgu.cs.bp.bpjs.internal;

import il.ac.bgu.cs.bp.bpjs.model.BEvent;
import java.lang.reflect.Field;
import java.util.Arrays;
import java.util.IdentityHashMap;
import java.util.List;
import java.util.Map;
import org.mozilla.javascript.Function;
import org.mozilla.javascript.Hashtable;
import org.mozilla.javascript.NativeContinuation;
import org.mozilla.javascript.Scriptable;
import org.mozilla.javascript.ScriptableObject;
import org.mozilla.javascript.SymbolKey;
import org.mozilla.javascript.Undefined;
import org.mozilla.javascript.Wrapper;

/**
 * Hashes continuations by position and variables. Continuations that are equal according to
 * {@link StructuralComparator} have the same hash, so it ignores the same details, such as the
 * order of properties. Values nested too deeply, and the global scope, are ignored too.
 */
public final class StructuralHash {

    private static final int MAX_DEPTH = 4;

    /** Known hashes, by remaining depth. Prevents repeated work when objects refer to each other. */
    private final List<Map<Object, Long>> known;

    private StructuralHash() {
        known = List.of(new IdentityHashMap<>(), new IdentityHashMap<>(), new IdentityHashMap<>(),
                        new IdentityHashMap<>(), new IdentityHashMap<>());
    }

    /**
     * Must be called inside a Rhino context.
     *
     * @param continuation a continuation, or {@code null}
     * @return its hash
     */
    public static long of(NativeContinuation continuation) {
        long hash = 0;
        if (continuation != null) {
            StructuralHash hasher = new StructuralHash();
            for (Object frame = continuation.getImplementation(); frame != null; frame = read(frame, "parentFrame")) {
                hash = mix(hash + (Integer) read(frame, "pc"));
                hash = mix(hash + hasher.sequence(StructuralComparator.variables(frame), MAX_DEPTH));
                hash = mix(hash + hasher.scopes((Scriptable) read(frame, "scope"), MAX_DEPTH));
            }
        }
        return hash;
    }

    /** Spreads the bits of {@code x}, so that sums of hashes rarely collide. */
    public static long mix(long x) {
        long y = (x + 0x9E3779B97F4A7C15L);
        y = (y ^ (y >>> 30)) * 0xBF58476D1CE4E5B9L;
        y = (y ^ (y >>> 27)) * 0x94D049BB133111EBL;
        return y ^ (y >>> 31);
    }

    /** Hashes a value. {@code depth} is how many more levels to enter. Deeper objects get the same hash. */
    private long value(Object v, int depth) {
        if (v == null) return 1;
        if (Undefined.isUndefined(v)) return 2;
        if (v instanceof CharSequence) return mix(v.toString().hashCode());
        if (v instanceof Integer || v instanceof Double) return mix(Double.doubleToLongBits(((Number) v).doubleValue()));
        if (v instanceof Boolean) return v.hashCode();
        if (v instanceof SymbolKey) return mix(((SymbolKey) v).getName().hashCode());
        if (v instanceof BEvent) return mix(((BEvent) v).getName().hashCode());
        if (v instanceof byte[]) return mix(Arrays.hashCode((byte[]) v));
        if (depth == 0) return 3;
        if (v instanceof Wrapper) return value(((Wrapper) v).unwrap(), depth - 1);
        if (v instanceof Object[]) return sequence((Object[]) v, depth - 1);

        Long hash = known.get(depth).get(v);
        if (hash == null) {
            hash = object(v, depth - 1);
            known.get(depth).put(v, hash);
        }
        return hash;
    }

    /** Hashes an object by its properties and private fields, and a function by its scopes. */
    private long object(Object o, int depth) {
        if (o instanceof Hashtable) {
            long[] sum = {4};
            ((Hashtable) o).forEach( e -> sum[0] += mix(value(e.key(), depth) + mix(value(e.value(), depth))) );
            return mix(sum[0]);
        }
        if (o instanceof Function) return scopes(((Function) o).getParentScope(), depth);

        long hash = (o instanceof ScriptableObject) ? properties((ScriptableObject) o, depth) : 5;
        for (Field f : StructuralComparator.fieldsOf(o.getClass())) {
            hash = mix(hash + value(StructuralComparator.read(f, o), depth));
        }
        return hash;
    }

    /** Hashes values by order. */
    private long sequence(Object[] values, int depth) {
        long hash = 6;
        for (Object v : values) {
            hash = mix(hash + value(v, depth));
        }
        return hash;
    }

    /** Hashes local scopes, up to the global one. */
    private long scopes(Scriptable first, int depth) {
        long hash = 7;
        for (Scriptable s = first; s != null && s.getParentScope() != null; s = s.getParentScope()) {
            hash = mix(hash + value(s, depth));
        }
        return hash;
    }

    /** Hashes properties. Their hashes are summed, so the order does not matter. */
    private long properties(ScriptableObject o, int depth) {
        long sum = 8;
        for (Object id : o.getAllIds()) {
            sum += mix(id.hashCode() + mix(value(StructuralComparator.valueOf(o, id), depth)));
        }
        return mix(sum);
    }

    private static Object read(Object frame, String fieldName) {
        return StructuralComparator.read(StructuralComparator.field(frame.getClass(), fieldName), frame);
    }
}

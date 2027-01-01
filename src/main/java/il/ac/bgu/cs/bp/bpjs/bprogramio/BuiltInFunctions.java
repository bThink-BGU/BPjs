package il.ac.bgu.cs.bp.bpjs.bprogramio;

import il.ac.bgu.cs.bp.bpjs.BPjs;
import java.io.Serializable;
import java.util.Arrays;
import java.util.IdentityHashMap;
import java.util.Map;
import org.mozilla.javascript.Context;
import org.mozilla.javascript.Function;
import org.mozilla.javascript.RhinoException;
import org.mozilla.javascript.Scriptable;
import org.mozilla.javascript.ScriptableObject;

/**
 * Names of the functions of standard objects, such as {@code Math.max}. These functions are
 * shared by all b-programs, so they are written by name. Copying them would change their identity.
 */
final class BuiltInFunctions {

    static final class Reference implements Serializable {
        private static final long serialVersionUID = 1L;
        private final String[] path;

        private Reference(String... aPath) {
            path = aPath;
        }

        Object resolve() {
            Object value = BPjs.getBPjsScope();
            for (String name : path) {
                value = ScriptableObject.getProperty((Scriptable) value, name);
            }
            return value;
        }
    }

    private static final Map<Object, Reference> REFERENCES = new IdentityHashMap<>();

    static {
        try (Context cx = BPjs.enterRhinoContext()) {
            ScriptableObject scope = BPjs.getBPjsScope();
            for (Object id : scope.getAllIds()) {
                Object value = valueOf(scope, id);
                if (value instanceof Function) REFERENCES.putIfAbsent(value, new Reference((String) id));
                if (!isStandard(value)) continue;
                addFunctionsOf((ScriptableObject) value, (String) id);
                Object prototype = valueOf((ScriptableObject) value, "prototype");
                if (isStandard(prototype)) addFunctionsOf((ScriptableObject) prototype, (String) id, "prototype");
            }
        }
    }

    private BuiltInFunctions() {}

    /** @return a reference to {@code obj}, or {@code null} if it is not a built-in function. */
    static Reference referenceTo(Object obj) {
        return obj instanceof Function ? REFERENCES.get(obj) : null;
    }

    /** Adds references to the functions of {@code owner}, an object found at {@code path}. */
    private static void addFunctionsOf(ScriptableObject owner, String... path) {
        for (Object id : owner.getAllIds()) {
            Object value = valueOf(owner, id);
            if (!(value instanceof Function)) continue;
            String[] valuePath = Arrays.copyOf(path, path.length + 1);
            valuePath[path.length] = (String) id;
            REFERENCES.putIfAbsent(value, new Reference(valuePath));
        }
    }

    /** Excludes Java packages, whose properties are created when read. */
    private static boolean isStandard(Object value) {
        return value instanceof ScriptableObject && !value.getClass().getSimpleName().startsWith("NativeJava");
    }

    private static Object valueOf(ScriptableObject owner, Object id) {
        try {
            return id instanceof String ? owner.get((String) id, owner) : null;
        } catch (RhinoException e) {
            return null; // e.g. getters of prototypes
        }
    }
}
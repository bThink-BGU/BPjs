package il.ac.bgu.cs.bp.bpjs.internal;

import il.ac.bgu.cs.bp.bpjs.BPjs;
import java.io.Externalizable;
import java.io.Serializable;
import java.lang.reflect.Field;
import java.lang.reflect.InaccessibleObjectException;
import java.lang.reflect.Method;
import java.lang.reflect.Modifier;
import java.math.BigInteger;
import java.nio.ByteBuffer;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collection;
import java.util.Deque;
import java.util.HashMap;
import java.util.HashSet;
import java.util.IdentityHashMap;
import java.util.Iterator;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import org.mozilla.javascript.BoundFunction;
import org.mozilla.javascript.Context;
import org.mozilla.javascript.Function;
import org.mozilla.javascript.Hashtable;
import org.mozilla.javascript.JavaAdapter;
import org.mozilla.javascript.NativeContinuation;
import org.mozilla.javascript.NativeGlobal;
import org.mozilla.javascript.NativeJavaPackage;
import org.mozilla.javascript.NativeJavaTopPackage;
import org.mozilla.javascript.RhinoException;
import org.mozilla.javascript.ScriptOrFn;
import org.mozilla.javascript.Scriptable;
import org.mozilla.javascript.ScriptableObject;
import org.mozilla.javascript.Symbol;
import org.mozilla.javascript.SymbolKey;
import org.mozilla.javascript.SymbolScriptable;
import org.mozilla.javascript.Undefined;
import org.mozilla.javascript.UniqueTag;
import org.mozilla.javascript.Wrapper;

/**
 * Compares continuations by structure. Unlike Rhino's {@code NativeContinuation.equalImplementations},
 * it also compares the contents of objects that keep them in private fields (such as {@code Set}
 * and {@code Date}), and values captured by functions.
 * Serializable Java objects that do not override {@code equals} are compared by their fields.
 *
 * <p>As in Rhino, the order of properties is ignored. So is the order of {@code Set} and
 * {@code Map} items.
 *
 * <p><b>Background:</b> a continuation is a paused b-thread. Rhino keeps it as a chain of call
 * frames, one for each function that is running. A frame has the position in the code
 * ({@code pc}), the scope, and the local variables. Rhino has no public access to these, or to
 * the contents of objects such as {@code Set}, so they are read from private fields. The field
 * names are those of Rhino 1.9.1.
 */
public final class StructuralComparator {

    /** Private fields to compare, by class name (in Rhino's package). Subclasses inherit them. */
    private static final Map<String, List<String>> PRIVATE_FIELDS = Map.ofEntries(
        Map.entry("NativeSet", List.of("entries")),
        Map.entry("NativeMap", List.of("entries")),
        Map.entry("NativeDate", List.of("date")),
        Map.entry("NativeNumber", List.of("doubleValue")),
        Map.entry("NativeString", List.of("string")),
        Map.entry("NativeBoolean", List.of("booleanValue")),
        Map.entry("NativeBigInt", List.of("bigIntValue")),
        Map.entry("NativeSymbol", List.of("key")),
        Map.entry("typedarrays.NativeArrayBuffer", List.of("buffer")),
        Map.entry("typedarrays.NativeArrayBufferView", List.of("arrayBuffer", "offset", "byteLength")),
        Map.entry("NativeArrayIterator", List.of("arrayLike", "index", "type")),
        Map.entry("ES6Iterator", List.of("exhausted")),
        Map.entry("JSFunction", List.of("lexicalThis")),
        Map.entry("BoundFunction", List.of("targetFunction", "boundThis", "boundArgs")),
        Map.entry("IdFunctionObject", List.of("methodId", "tag", "idcall")),
        Map.entry("LambdaFunction", List.of("name")),
        Map.entry("NativeContinuation", List.of("implementation")),
        Map.entry("Interpreter$CallFrame", List.of("pc", "frameIndex", "parentFrame", "thisObj", "fnOrScript", "scope")),
        // these are found on the stack, when a b-thread syncs in the middle of an expression or a loop
        Map.entry("ScriptRuntime$LookupResult", List.of("result", "thisObj", "name")),
        Map.entry("ScriptRuntime$IdEnumeration",
                  List.of("obj", "ids", "used", "currentId", "index", "enumType", "enumNumbers", "iterator"))
    );
    private static final String RHINO_PACKAGE = "org.mozilla.javascript.";
    private static final String FRAME_CLASS = RHINO_PACKAGE + "Interpreter$CallFrame";
    private static final Map<Class<?>, List<Field>> FIELDS = new ConcurrentHashMap<>();
    private static final Map<Class<?>, Optional<List<Field>>> SAVED_FIELDS = new ConcurrentHashMap<>();
    private static final List<Field> FRAME_FIELDS;
    private static final Method START_OPERATION;
    private static final Method GET_IDS;

    static {
        try {
            Class<?> frame = Class.forName(FRAME_CLASS);
            FRAME_FIELDS = List.of(field(frame, "varSource"), field(frame, "stack"), field(frame, "sDbl"));
            START_OPERATION = Class.forName(RHINO_PACKAGE + "SlotMapOwner").getDeclaredMethod("startCompoundOp", boolean.class);
            START_OPERATION.setAccessible(true);
            GET_IDS = ScriptableObject.class.getDeclaredMethod("getIds",
                Class.forName(RHINO_PACKAGE + "CompoundOperationMap"), boolean.class, boolean.class);
            GET_IDS.setAccessible(true);
        } catch (ReflectiveOperationException e) {
            throw new ExceptionInInitializerError(e);
        }
    }

    /** Objects already matched, in both directions. This also handles cycles. */
    private final Map<Object, Object> matches = new IdentityHashMap<>();
    private final Map<Object, Object> reverseMatches = new IdentityHashMap<>();
    /** Keys of {@link #matches}, by order of insertion. */
    private final Deque<Object> matchOrder = new ArrayDeque<>();

    /** Whether to look into objects that both continuations refer to. */
    private final boolean enterShared;

    private StructuralComparator(boolean shouldEnterShared) {
        enterShared = shouldEnterShared;
    }

    /**
     * @param a a continuation
     * @param b another continuation
     * @return {@code true} iff both are at the same position, with equal values.
     */
    public static boolean areEqual(NativeContinuation a, NativeContinuation b) {
        try (Context cx = BPjs.enterRhinoContext()) {
            Object frameA = a.getImplementation();
            Object frameB = b.getImplementation();
            if (!new StructuralComparator(false).compare(frameA, frameB)) return false;
            // When the global scope is shared, a reference to a global object and a reference to
            // a copy of it look the same. Entering the scope detects this, but takes longer.
            return ScriptableObject.getTopLevelScope(a) != ScriptableObject.getTopLevelScope(b)
                || new StructuralComparator(true).compare(frameA, frameB);
        }
    }

    /**
     * @param o an object
     * @return values that {@code o} keeps in private fields, comparable using
     *         {@link ScriptableUtils#jsEquals(Object, Object)}. Empty for functions.
     */
    static List<Object> privateContents(ScriptableObject o) {
        List<Object> contents = new ArrayList<>();
        if (o instanceof Function) return contents;
        List<Field> fields = fieldsOf(o.getClass());
        if (!fields.isEmpty()) contents.add(o.getClassName());
        for (Field f : fields) {
            Object value = read(f, o);
            if (value instanceof Hashtable) {
                Set<Object> items = new HashSet<>();
                items((Hashtable) value).forEach( i -> items.add(Arrays.asList(i)) );
                value = items;
            } else if (value instanceof byte[]) {
                value = ByteBuffer.wrap((byte[]) value);
            } else if (value instanceof SymbolKey) {
                value = ((SymbolKey) value).getName();
            }
            contents.add(value);
        }
        return contents;
    }

    /** Compares pairs of objects, given as a1, b1, a2, b2, with everything they refer to. */
    private boolean compare(Object... pair) {
        // A queue instead of recursion, since object graphs can be deep.
        Deque<Object[]> pending = new ArrayDeque<>();
        for (int i = 0; i < pair.length; i += 2) {
            pending.push(new Object[]{pair[i], pair[i + 1]});
        }
        while (!pending.isEmpty()) {
            Object[] next = pending.pop();
            if (!compareShallow(next[0], next[1], pending)) return false;
        }
        return true;
    }

    /** Compares two objects, and adds the pairs they lead to to {@code pending}. */
    private boolean compareShallow(Object a, Object b, Deque<Object[]> pending) {
        if (a == b && !enterShared) return true;
        if (a == null || b == null) return a == b;
        if (Undefined.isUndefined(a)) return Undefined.isUndefined(b);

        if (a instanceof CharSequence) return b instanceof CharSequence && a.toString().equals(b.toString());
        if (a instanceof Number) return b instanceof Number && sameNumber((Number) a, (Number) b);
        if (a instanceof SymbolKey) {
            return b instanceof SymbolKey && Objects.equals(((SymbolKey) a).getName(), ((SymbolKey) b).getName());
        }
        if (a instanceof Wrapper) {
            if (!(b instanceof Wrapper)) return false;
            pending.push(new Object[]{((Wrapper) a).unwrap(), ((Wrapper) b).unwrap()});
            return true;
        }
        if (a instanceof Object[]) return b instanceof Object[] && addAll((Object[]) a, (Object[]) b, pending);
        if (a.getClass().isArray()) return Objects.deepEquals(a, b);
        if (a instanceof Hashtable) return b instanceof Hashtable && compareItems(items((Hashtable) a), items((Hashtable) b), pending);

        if (a instanceof NativeGlobal || a instanceof JavaAdapter) return a.getClass() == b.getClass(); // stateless

        List<Field> fields = fieldsOf(a.getClass());
        if (fields.isEmpty() && !(a instanceof Scriptable || a instanceof ScriptOrFn || a instanceof Collection || a instanceof Map)) {
            if (a.equals(b)) return true;
            fields = savedFieldsOf(a.getClass());
            if (fields == null) return false;
        }

        if (matches.containsKey(a)) return matches.get(a) == b;
        if (reverseMatches.containsKey(b)) return false;
        matches.put(a, b);
        reverseMatches.put(b, a);
        matchOrder.push(a);

        if (!(a instanceof Scriptable)) { // JavaScript arrays and objects are also Lists and Maps
            if (a instanceof List) return b instanceof List && addAll(((List<?>) a).toArray(), ((List<?>) b).toArray(), pending);
            if (a instanceof Set) return b instanceof Set && compareItems(items((Set<?>) a), items((Set<?>) b), pending);
            if (a instanceof Map) return b instanceof Map && compareItems(items((Map<?, ?>) a), items((Map<?, ?>) b), pending);
            if (a instanceof Collection) return a.equals(b);
        }
        if (a instanceof NativeJavaTopPackage) return b instanceof NativeJavaTopPackage;
        if (a instanceof NativeJavaPackage) return a.equals(b);

        if (a.getClass() != b.getClass()) return false;
        if (a instanceof ScriptOrFn && !source(a).equals(source(b))) return false;
        if (a instanceof Scriptable && !addProperties((Scriptable) a, (Scriptable) b, pending)) return false;
        for (Field f : fields) {
            pending.push(new Object[]{read(f, a), read(f, b)});
        }
        return !a.getClass().getName().equals(FRAME_CLASS) || addAll(variables(a), variables(b), pending);
    }

    /** Adds each pair of items to {@code pending}. Returns {@code false} if the lengths differ. */
    private static boolean addAll(Object[] a, Object[] b, Deque<Object[]> pending) {
        if (a.length != b.length) return false;
        for (int i = 0; i < a.length; i++) {
            pending.push(new Object[]{a[i], b[i]});
        }
        return true;
    }

    /** Like {@link #addAll}, for the properties, prototypes, and scopes of JavaScript objects. */
    private static boolean addProperties(Scriptable a, Scriptable b, Deque<Object[]> pending) {
        Map<Object, Object> propertiesOfA = properties(a);
        Map<Object, Object> propertiesOfB = properties(b);
        if (!propertiesOfA.keySet().equals(propertiesOfB.keySet())) return false;
        propertiesOfA.forEach( (id, value) -> pending.push(new Object[]{value, propertiesOfB.get(id)}) );
        pending.push(new Object[]{a.getPrototype(), b.getPrototype()});
        pending.push(new Object[]{a.getParentScope(), b.getParentScope()});
        return true;
    }

    /** Returns the properties of {@code s}. Symbols are replaced by a list with their name. */
    private static Map<Object, Object> properties(Scriptable s) {
        Map<Object, Object> properties = new HashMap<>();
        for (Object id : ids(s)) {
            // These only throw an error, and stop doing so in copies.
            if (s instanceof BoundFunction && ("caller".equals(id) || "arguments".equals(id))) continue;
            // Copying a symbol creates another symbol, so symbols are matched by their names.
            Object key = id instanceof Symbol ? List.of(((Symbol) id).getName()) : id;
            if (properties.containsKey(key)) throw new IllegalStateException("Symbols share a name: " + key);
            properties.put(key, valueOf(s, id));
        }
        return properties;
    }

    /** Includes symbols and non-enumerable properties. */
    private static Object[] ids(Scriptable s) {
        if (!(s instanceof ScriptableObject)) return s.getIds();
        try (AutoCloseable operation = (AutoCloseable) START_OPERATION.invoke(s, false)) {
            return (Object[]) GET_IDS.invoke(s, operation, true, true);
        } catch (Exception e) {
            throw new IllegalStateException(e);
        }
    }

    /** Reads a property. Its name can be a string, a number, or a symbol. */
    private static Object valueOf(Scriptable s, Object id) {
        try {
            if (id instanceof Symbol) return ((SymbolScriptable) s).get((Symbol) id, s);
            return id instanceof Integer ? s.get((int) id, s) : s.get((String) id, s);
        } catch (RhinoException e) {
            return "cannot be read"; // e.g. "caller" of a bound function
        }
    }

    /** Compares collections of [key, value] items, regardless of their order. */
    private boolean compareItems(List<Object[]> a, List<Object[]> b, Deque<Object[]> pending) {
        if (a.size() != b.size()) return false;
        Map<Object, Object> primitives = new HashMap<>();
        List<Object[]> objects = new ArrayList<>();
        for (Object[] item : b) {
            if (isPrimitive(item[0])) {
                primitives.put(normalized(item[0]), item[1]);
            } else {
                objects.add(item);
            }
        }
        for (Object[] item : a) {
            if (isPrimitive(item[0])) {
                Object key = normalized(item[0]);
                if (!primitives.containsKey(key)) return false;
                pending.push(new Object[]{item[1], primitives.get(key)});
            } else if (!removeMatch(item, objects)) {
                return false;
            }
        }
        return true;
    }

    /**
     * Removes the first candidate that equals {@code item}. Returns {@code false} if there is none.
     * Comparing a candidate adds {@link #matches}, so these are removed if it is not equal.
     */
    private boolean removeMatch(Object[] item, List<Object[]> candidates) {
        for (Iterator<Object[]> it = candidates.iterator(); it.hasNext(); ) {
            Object[] candidate = it.next();
            int matchCount = matchOrder.size();
            if (compare(item[0], candidate[0], item[1], candidate[1])) {
                it.remove();
                return true;
            }
            while (matchOrder.size() > matchCount) {
                reverseMatches.remove(matches.remove(matchOrder.pop()));
            }
        }
        return false;
    }

    private static List<Object[]> items(Hashtable table) {
        List<Object[]> items = new ArrayList<>();
        table.forEach( e -> items.add(new Object[]{e.key(), e.value()}) );
        return items;
    }

    private static List<Object[]> items(Map<?, ?> map) {
        List<Object[]> items = new ArrayList<>();
        map.forEach( (k, v) -> items.add(new Object[]{k, v}) );
        return items;
    }

    private static List<Object[]> items(Set<?> set) {
        List<Object[]> items = new ArrayList<>();
        set.forEach( v -> items.add(new Object[]{v, null}) );
        return items;
    }

    private static boolean isPrimitive(Object key) {
        return key == null || key instanceof CharSequence || key instanceof Number
                || key instanceof Boolean || Undefined.isUndefined(key);
    }

    /** Returns the same key for equal primitives, such as the integer 1 and the double 1.0. */
    private static Object normalized(Object primitive) {
        if (primitive instanceof CharSequence) return primitive.toString();
        if (primitive instanceof Integer) return ((Integer) primitive).doubleValue();
        return primitive;
    }

    private static boolean sameNumber(Number a, Number b) {
        // Rhino may store the same number as an Integer or as a Double.
        return a.equals(b) || (!isLarge(a) && !isLarge(b) && Double.compare(a.doubleValue(), b.doubleValue()) == 0);
    }

    /** Whether converting {@code n} to double may lose information. */
    private static boolean isLarge(Number n) {
        return n instanceof BigInteger || n instanceof Long || n instanceof java.math.BigDecimal;
    }

    private static String source(Object scriptOrFn) {
        return String.valueOf(((ScriptOrFn<?>) scriptOrFn).getDescriptor().getRawSource());
    }

    /** Returns the local variables and temporary values of a call frame. Rhino keeps numbers separately. */
    private static Object[] variables(Object frame) {
        Object source = read(FRAME_FIELDS.get(0), frame); // variables may be stored in another frame
        Object[] stack = ((Object[]) read(FRAME_FIELDS.get(1), source)).clone();
        double[] numbers = (double[]) read(FRAME_FIELDS.get(2), source);
        for (int i = 0; i < stack.length; i++) {
            if (stack[i] == UniqueTag.DOUBLE_MARK) stack[i] = numbers[i];
        }
        return stack;
    }

    /** Returns the {@link #PRIVATE_FIELDS} of a class and its superclasses. */
    private static List<Field> fieldsOf(Class<?> aClass) {
        return FIELDS.computeIfAbsent(aClass, c -> {
            List<Field> fields = new ArrayList<>();
            for (Class<?> k = c; k != null; k = k.getSuperclass()) {
                if (k.getName().startsWith(RHINO_PACKAGE)) {
                    for (String name : PRIVATE_FIELDS.getOrDefault(k.getName().substring(RHINO_PACKAGE.length()), List.of())) {
                        fields.add(field(k, name));
                    }
                }
            }
            return fields;
        });
    }

    /**
     * @return the fields that are copied with objects of class {@code c}, or {@code null} if
     *         these objects should be compared using {@code equals}.
     */
    private static List<Field> savedFieldsOf(Class<?> c) {
        return SAVED_FIELDS.computeIfAbsent(c, k -> Optional.ofNullable(findSavedFields(k))).orElse(null);
    }

    /** Finds the result of {@link #savedFieldsOf(Class)}, which keeps it. */
    private static List<Field> findSavedFields(Class<?> c) {
        try {
            if (!Serializable.class.isAssignableFrom(c) || Externalizable.class.isAssignableFrom(c)
                || c.getMethod("equals", Object.class).getDeclaringClass() != Object.class) return null;
            List<Field> fields = new ArrayList<>();
            for (Class<?> k = c; k != Object.class; k = k.getSuperclass()) {
                for (Field f : k.getDeclaredFields()) {
                    if (Modifier.isStatic(f.getModifiers())) continue;
                    if (!Serializable.class.isAssignableFrom(k)) return null; // this field is not copied
                    if (Modifier.isTransient(f.getModifiers())) continue;
                    f.setAccessible(true);
                    fields.add(f);
                }
            }
            return fields;
        } catch (NoSuchMethodException | InaccessibleObjectException e) {
            return null;
        }
    }

    static Field field(Class<?> aClass, String name) {
        try {
            Field f = aClass.getDeclaredField(name);
            f.setAccessible(true);
            return f;
        } catch (NoSuchFieldException e) {
            throw new IllegalStateException("Unsupported Rhino version: " + aClass + " has no field " + name, e);
        }
    }

    static Object read(Field f, Object o) {
        try {
            return f.get(o);
        } catch (IllegalAccessException e) {
            throw new IllegalStateException(e);
        }
    }
}
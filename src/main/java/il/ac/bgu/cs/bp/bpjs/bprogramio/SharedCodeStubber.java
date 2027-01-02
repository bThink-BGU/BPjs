package il.ac.bgu.cs.bp.bpjs.bprogramio;

import java.lang.reflect.Field;
import java.lang.reflect.InaccessibleObjectException;
import java.util.ArrayList;
import java.util.IdentityHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import org.mozilla.javascript.JSDescriptor;

/**
 * Makes copied JavaScript functions share the code of the original ones. The
 * stream holds positions in a table kept here, so only the same instance can
 * read it. Use a new instance for each copy. Not thread-safe.
 *
 * <p><b>Background:</b> Rhino keeps the code of a function in a {@code JSDescriptor}, which
 * refers to its bytecode, an {@code InterpreterData}. Running the function does not change
 * them, except for the case described in {@link #canStub}.
 */
class SharedCodeStubber implements SerializationStubber {

    private static final String ID = "shared-code";

    /** Holds a function's bytecode. Package-private in Rhino. */
    private static final Class<?> INTERPRETER_DATA;
    private static final Field TEMPLATES;
    private static final Field NESTED;
    private static final boolean CAN_INSPECT;

    static {
        boolean canInspect;
        try {
            INTERPRETER_DATA = Class.forName("org.mozilla.javascript.InterpreterData");
            TEMPLATES = INTERPRETER_DATA.getDeclaredField("itsTemplateLiterals");
            NESTED = INTERPRETER_DATA.getDeclaredField("itsNestedFunctions");
        } catch (ReflectiveOperationException ex) {
            throw new ExceptionInInitializerError(ex);
        }
        try {
            TEMPLATES.setAccessible(true);
            NESTED.setAccessible(true);
            canInspect = true;
        } catch (InaccessibleObjectException ex) {
            // Rhino is a named module. Code is copied, not shared.
            canInspect = false;
        }
        CAN_INSPECT = canInspect;
    }

    private final Map<Object, StreamObjectStub> stubs = new IdentityHashMap<>();
    private final List<Object> code = new ArrayList<>();
    private final Map<Object, Boolean> sharable = new IdentityHashMap<>();

    @Override
    public String getId() {
        return ID;
    }

    @Override
    public Set<Class> getClasses() {
        return Set.of(JSDescriptor.class, INTERPRETER_DATA);
    }

    /**
     * Rhino caches the strings of tagged templates inside the code, so code that
     * has them, or contains a function that does, must be copied.
     */
    @Override
    public boolean canStub(Object in) {
        if (!CAN_INSPECT) {
            return false;
        }
        Boolean known = sharable.get(in);
        if (known == null) {
            known = isSharable(in);
            sharable.put(in, known);
        }
        return known;
    }

    private boolean isSharable(Object in) {
        if (in instanceof JSDescriptor) {
            JSDescriptor<?> descriptor = (JSDescriptor<?>) in;
            Object bytecode = descriptor.getCode();
            return (!INTERPRETER_DATA.isInstance(bytecode) || canStub(bytecode))
                && descriptor.getNestedFunctions().stream().allMatch(this::canStub);
        }
        try {
            if (TEMPLATES.get(in) != null) {
                return false;
            }
            Object[] nested = (Object[]) NESTED.get(in);
            if (nested != null) {
                for (Object function : nested) {
                    if (!canStub(function)) {
                        return false;
                    }
                }
            }
            return true;
        } catch (IllegalAccessException ex) {
            throw new IllegalStateException(ex);
        }
    }

    @Override
    public StreamObjectStub stubFor(Object in) {
        return stubs.computeIfAbsent(in, newCode -> {
            code.add(newCode);
            return new StreamObjectStub(ID, code.size() - 1);
        });
    }

    @Override
    public Object objectFor(StreamObjectStub aStub) {
        return code.get((Integer) aStub.getData());
    }
}
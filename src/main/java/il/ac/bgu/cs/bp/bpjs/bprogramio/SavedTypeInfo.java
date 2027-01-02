package il.ac.bgu.cs.bp.bpjs.bprogramio;

import java.io.Serializable;
import java.util.ArrayList;
import java.util.List;
import org.mozilla.javascript.lc.type.ParameterizedTypeInfo;
import org.mozilla.javascript.lc.type.TypeInfo;
import org.mozilla.javascript.lc.type.TypeInfoFactory;

/**
 * Written instead of a {@link TypeInfo}, which is not serializable. Rhino keeps these in its
 * wrappers of Java lists, maps, and arrays, and converts new items to the types they describe.
 *
 * <p>A type variable, such as {@code T extends Number}, is replaced by its bound. The type
 * parameters of array items, as in {@code List<String>[]}, are not saved.
 */
final class SavedTypeInfo implements Serializable {

    private static final long serialVersionUID = 1L;

    /** {@code null} if the type is not known. */
    private final Class<?> type;

    /** These are replaced by {@link SavedTypeInfo}s too, when written. */
    private final List<TypeInfo> params;

    SavedTypeInfo(TypeInfo info) {
        type = info == TypeInfo.NONE ? null : info.asClass();
        params = info instanceof ParameterizedTypeInfo
            ? new ArrayList<>(((ParameterizedTypeInfo) info).params()) : new ArrayList<>();
    }

    /** Called by Java when reading. The result is used instead of this object. */
    private Object readResolve() {
        if (type == null) return TypeInfo.NONE;
        TypeInfo info = TypeInfoFactory.GLOBAL.create(type);
        return params.isEmpty() ? info : TypeInfoFactory.GLOBAL.attachParam(info, params);
    }
}

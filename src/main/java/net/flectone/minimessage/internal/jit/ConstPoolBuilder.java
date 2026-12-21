package net.flectone.minimessage.internal.jit;

import net.flectone.minimessage.tag.StandardTag;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.format.Style;
import net.kyori.adventure.text.format.TextColor;
import org.jspecify.annotations.NonNull;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * Deduplicating constant pool builder for generated hidden classes.
 *
 * <p>Every template literal, style, component, and object reference is stored in {@code classData}
 * rather than Java source literals (eliminating code-injection vectors) and deduplicated to keep
 * generated {@code <clinit>} and classfile sizes compact.</p>
 */
final class ConstPoolBuilder {

    private final List<Object> values = new ArrayList<>(16);
    private final List<String> types = new ArrayList<>(16);
    private final Map<PoolKey, Integer> indexByKey = new HashMap<>(16);

    int add(@NonNull String typeName, @NonNull Object value) {
        PoolKey key = PoolKey.of(typeName, value);
        Integer existing = indexByKey.get(key);
        if (existing != null) {
            return existing;
        }
        int idx = values.size();
        values.add(value);
        types.add(typeName);
        indexByKey.put(key, idx);
        return idx;
    }

    int size() {
        return values.size();
    }

    void emitDeclarations(@NonNull StringBuilder out) {
        out.append("  private static final Object[] D = JitGuards.loadClassData(MethodHandles.lookup());\n");
        for (int i = 0; i < values.size(); i++) {
            String type = types.get(i);
            out.append("  private static final ").append(type).append(" K").append(i)
                    .append(" = (").append(type).append(") D[").append(i).append("];\n");
        }
    }

    Object @NonNull [] toArray() {
        return values.toArray();
    }

    private sealed interface PoolKey permits ValueKey, ArrayKey, IdentityKey {

        static @NonNull PoolKey of(@NonNull String typeName, @NonNull Object value) {
            if (value instanceof String || value instanceof Style || value instanceof Component) {
                return new ValueKey(typeName, value);
            }
            if (value instanceof String[] arr) {
                return new ArrayKey(typeName, arr);
            }
            if (value instanceof TextColor[] arr) {
                return new ArrayKey(typeName, arr);
            }
            if (value instanceof StandardTag[] arr) {
                return new ArrayKey(typeName, arr);
            }
            return new IdentityKey(typeName, value);
        }

    }

    private record ValueKey(@NonNull String typeName, @NonNull Object value) implements PoolKey {
    }

    private static final class ArrayKey implements PoolKey {
        private final String typeName;
        private final Object[] array;
        private final int hash;

        private ArrayKey(@NonNull String typeName, Object @NonNull [] array) {
            this.typeName = typeName;
            this.array = array;
            this.hash = 31 * typeName.hashCode() + Arrays.hashCode(array);
        }

        @Override
        public int hashCode() {
            return hash;
        }

        @Override
        public boolean equals(Object obj) {
            return obj instanceof ArrayKey other
                    && typeName.equals(other.typeName)
                    && Arrays.equals(array, other.array);
        }
    }

    private static final class IdentityKey implements PoolKey {
        private final String typeName;
        private final Object ref;
        private final int hash;

        private IdentityKey(@NonNull String typeName, @NonNull Object ref) {
            this.typeName = typeName;
            this.ref = ref;
            this.hash = 31 * typeName.hashCode() + System.identityHashCode(ref);
        }

        @Override
        public int hashCode() {
            return hash;
        }

        @Override
        public boolean equals(Object obj) {
            return obj instanceof IdentityKey other
                    && typeName.equals(other.typeName)
                    && ref == other.ref;
        }
    }

}

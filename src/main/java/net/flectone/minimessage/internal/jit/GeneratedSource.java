package net.flectone.minimessage.internal.jit;

import org.jspecify.annotations.NonNull;

/**
 * Pure value produced by source emitters: Java source code plus deduplicated {@code classData}
 * array to pass to {@code MethodHandles.Lookup#defineHiddenClassWithClassData}.
 */
record GeneratedSource(
        @NonNull String className,
        @NonNull String source,
        Object @NonNull [] classData
) {
}

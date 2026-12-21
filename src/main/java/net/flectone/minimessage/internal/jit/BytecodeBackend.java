package net.flectone.minimessage.internal.jit;

import org.jspecify.annotations.NonNull;

/**
 * Pluggable bytecode compilation backend transforming a {@link GeneratedSource} into JVM class bytes.
 */
interface BytecodeBackend {

    sealed interface CompileResult permits CompileResult.Compiled, CompileResult.TooLarge {

        record Compiled(byte @NonNull [] bytecode) implements CompileResult {
        }

        record TooLarge(int bytecodeBytes) implements CompileResult {
        }

    }

    @NonNull CompileResult compile(@NonNull GeneratedSource source, int maxClassfileBytes) throws Exception;

}

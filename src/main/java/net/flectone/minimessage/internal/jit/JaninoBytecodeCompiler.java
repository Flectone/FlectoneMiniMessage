package net.flectone.minimessage.internal.jit;

import org.codehaus.janino.ClassLoaderIClassLoader;
import org.codehaus.janino.Java;
import org.codehaus.janino.Parser;
import org.codehaus.janino.Scanner;
import org.codehaus.janino.UnitCompiler;
import org.codehaus.janino.util.ClassFile;
import org.jspecify.annotations.NonNull;

import java.io.StringReader;
import java.util.ArrayList;
import java.util.List;

/**
 * Worker-confined Janino {@link BytecodeBackend} compiling generated Java source to JVM bytecode.
 *
 * <p>Confined strictly to the single active worker inside {@link JitWorkerPool}; JMM happens-before
 * across idle thread expiry and respawn is guaranteed by {@code ThreadPoolExecutor}'s internal ctl handoff.</p>
 */
final class JaninoBytecodeCompiler implements BytecodeBackend {

    private final ClassLoaderIClassLoader iclassLoader =
            new ClassLoaderIClassLoader(JaninoBytecodeCompiler.class.getClassLoader());

    @Override
    public @NonNull CompileResult compile(@NonNull GeneratedSource source, int maxClassfileBytes) throws Exception {
        Parser parser = new Parser(new Scanner(null, new StringReader(source.source())));
        Java.AbstractCompilationUnit cu = parser.parseAbstractCompilationUnit();
        UnitCompiler uc = new UnitCompiler(cu, iclassLoader);
        uc.setTargetVersion(8);
        List<ClassFile> classFiles = new ArrayList<>(1);
        uc.compileUnit(false, false, false, classFiles);
        byte[] bytecode = classFiles.getFirst().toByteArray();
        if (bytecode.length > maxClassfileBytes) {
            return new CompileResult.TooLarge(bytecode.length);
        }
        return new CompileResult.Compiled(bytecode);
    }

}

package steady;

import java.io.IOException;
import java.lang.classfile.ClassFile;
import java.lang.classfile.ClassHierarchyResolver;
import java.lang.classfile.ClassTransform;
import java.lang.classfile.CodeBuilder;
import java.lang.classfile.CodeElement;
import java.lang.classfile.CodeTransform;
import java.lang.constant.ClassDesc;
import java.lang.constant.MethodTypeDesc;
import java.lang.instrument.ClassFileTransformer;
import java.lang.instrument.Instrumentation;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;
import java.security.ProtectionDomain;
import java.util.Map;
import java.util.Set;

/**
 * Keeps a test process from standing still ({@link Signals}) and shows that it lives: the file {@code alive-<pid>} in the
 * folder of the argument is touched every 5 seconds. The guard in messages.root.gradle.kts ends a process that stops doing so.
 */
public final class Agent {
    private Agent() {}

    /** Not classes of Android: Robolectric loads those once for each Android version, away from the others. */
    private static final Map<String, Set<String>> OFTEN = Map.of(
        "java/lang/ThreadLocal", Set.of("get"));
    private static final Map<String, Set<String>> EACH = Map.of(
        "java/util/concurrent/ThreadPoolExecutor", Set.of("getTask"),
        "java/util/concurrent/FutureTask", Set.of("run"),
        "java/util/concurrent/locks/LockSupport", Set.of("park", "parkNanos", "unpark"),
        "kotlin/coroutines/jvm/internal/BaseContinuationImpl", Set.of("resumeWith"));

    public static void premain(String folder, Instrumentation java) throws Exception {
        if (Signals.NEEDED) {
            Signals.start();
            java.addTransformer(new Hooks(), true);
            for (var loaded : java.getAllLoadedClasses()) {
                var name = loaded.getName().replace('.', '/');
                if (OFTEN.containsKey(name) || EACH.containsKey(name)) java.retransformClasses(loaded);
            }
        }
        var alive = new Thread(() -> alive(Path.of(folder)), "steady");
        alive.setDaemon(true);
        alive.start();
    }

    private static void alive(Path folder) {
        var pid = ProcessHandle.current().pid();
        try {
            Files.createDirectories(folder);
            while (true) {
                // All threads must stop for this, and one that stands still does not: then this one waits too.
                Thread.getAllStackTraces();
                Files.writeString(folder.resolve("alive-" + pid), "");
                for (String one; (one = Signals.found.poll()) != null; ) Files.writeString(folder.resolve("signals-" + pid + ".txt"), one + "\n", StandardOpenOption.CREATE, StandardOpenOption.APPEND);
                Thread.sleep(5_000);
            }
        } catch (IOException | InterruptedException e) {
            System.err.println("steady: " + e);
        }
    }

    private static final class Hooks implements ClassFileTransformer {
        @Override public byte[] transform(ClassLoader loader, String name, Class<?> old, ProtectionDomain domain, byte[] bytes) {
            if (name == null) return null;
            var often = OFTEN.get(name);
            var methods = often != null ? often : EACH.get(name);
            if (methods == null) return null;
            try {
                var call = often != null ? "sometimes" : "repair";
                var first = new CodeTransform() {
                    @Override public void atStart(CodeBuilder code) { code.invokestatic(ClassDesc.of("steady.Signals"), call, MethodTypeDesc.ofDescriptor("()V")); }
                    @Override public void accept(CodeBuilder code, CodeElement element) { code.with(element); }
                };
                // Reads the files of other classes and never loads them: this one is only half loaded.
                var others = ClassHierarchyResolver.ofResourceParsing(loader == null ? ClassLoader.getSystemClassLoader() : loader);
                var file = ClassFile.of(ClassFile.ClassHierarchyResolverOption.of(others));
                return file.transformClass(file.parse(bytes), ClassTransform.transformingMethodBodies(m -> methods.contains(m.methodName().stringValue()), first));
            } catch (Throwable e) {
                System.err.println("steady: " + name + " " + e);
                return null;
            }
        }
    }
}

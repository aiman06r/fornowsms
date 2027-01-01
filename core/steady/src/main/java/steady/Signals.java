package steady;

import java.lang.foreign.FunctionDescriptor;
import java.lang.foreign.Linker;
import java.lang.foreign.MemorySegment;
import java.lang.foreign.ValueLayout;
import java.lang.invoke.MethodHandle;
import java.util.concurrent.ConcurrentLinkedQueue;
import java.util.concurrent.atomic.AtomicInteger;

/**
 * On a Mac, threads of a test process can suddenly have all signals blocked. Java then stands still for ever at the next
 * null pointer or pause for a collection, because it needs a signal for both. This sets the running thread right again.
 * {@link Agent} calls it at the start of methods that every busy thread runs often.
 */
public final class Signals {
    private Signals() {}

    /** Only SIGQUIT is blocked, as Java itself has it. */
    private static final int NORMAL = 1 << 2;
    private static final int SET = 3;
    private static final int[] WANTED = {NORMAL};
    private static final MethodHandle MASK;
    /** Windows has no such signals, so there is nothing to set right. */
    static final boolean NEEDED = !System.getProperty("os.name").startsWith("Windows");
    /** False until all is loaded: loading runs the same methods. */
    private static volatile boolean ready;
    private static int calls;

    /** What was wrong, for the report. */
    static final ConcurrentLinkedQueue<String> found = new ConcurrentLinkedQueue<>();
    static final AtomicInteger count = new AtomicInteger();

    static {
        var linker = Linker.nativeLinker();
        MASK = !NEEDED ? null : linker.downcallHandle(linker.defaultLookup().find("pthread_sigmask").orElseThrow(),
            FunctionDescriptor.of(ValueLayout.JAVA_INT, ValueLayout.JAVA_INT, ValueLayout.ADDRESS, ValueLayout.ADDRESS), Linker.Option.critical(true));
    }

    static void start() {
        for (int i = 0; i < 100; i++) set();
        found.clear();
        ready = true;
    }

    private static int set() {
        int[] old = {NORMAL};
        try {
            int ignored = (int) MASK.invokeExact(SET, MemorySegment.ofArray(WANTED), MemorySegment.ofArray(old));
        } catch (Throwable e) {
            throw new AssertionError(e);
        }
        return old[0];
    }

    public static void repair() {
        if (!ready) return;
        int old = set();
        if (old != NORMAL && count.incrementAndGet() <= 50) {
            var text = new StringBuilder(java.time.LocalTime.now() + " " + Thread.currentThread().getName() + " " + Integer.toHexString(old));
            for (var at : new Throwable().getStackTrace()) text.append("\n    ").append(at);
            found.add(text.toString());
        }
    }

    /** For methods that run millions of times: every 64th call. The count may be wrong between threads; that does no harm. */
    public static void sometimes() {
        if ((++calls & 63) == 0) repair();
    }
}

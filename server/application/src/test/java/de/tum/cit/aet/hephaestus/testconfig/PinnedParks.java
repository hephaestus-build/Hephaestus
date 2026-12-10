package de.tum.cit.aet.hephaestus.testconfig;

import java.time.Duration;
import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.atomic.AtomicReference;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import jdk.jfr.consumer.RecordedFrame;
import jdk.jfr.consumer.RecordedStackTrace;
import jdk.jfr.consumer.RecordingStream;
import org.jspecify.annotations.Nullable;

/**
 * The parks that pinned a virtual thread to its carrier, as the JDK records them ({@code jdk.VirtualThreadPinned}). Since
 * JDK 24 a monitor no longer pins (JEP 491), but a park in a native frame or a class initializer still does, and enough
 * of them stall every virtual thread.
 */
public final class PinnedParks {

    /** How the JDK names a virtual thread's wait for another thread to run a class initializer. */
    private static final Pattern INITIALIZATION_WAIT =
            Pattern.compile("Waited for initialization of (\\S+) by another thread");

    private static final Duration SHORT_WAIT_LIMIT = Duration.ofMillis(100);

    private PinnedParks() {}

    /**
     * Whether the integration tier leaves a pinned park out as the first use of a library class: a virtual thread waited
     * for another thread to run the class's initializer, which happens once per JVM, for less than
     * {@link #SHORT_WAIT_LIMIT}. A park inside an initializer, a longer wait, and a wait for one of our classes still
     * count: a longer wait can mean an initializer that blocks on a host lookup or a file read.
     * {@code application/build.gradle.kts} applies the same rule to the integration tier's recording; this method is its
     * tested form.
     */
    public static boolean shortLibraryInitializationWait(@Nullable String pinnedReason, Duration duration) {
        if (pinnedReason == null) return false;
        Matcher wait = INITIALIZATION_WAIT.matcher(pinnedReason);
        return wait.matches()
                && !wait.group(1).startsWith("de.tum.cit.aet.hephaestus.")
                && duration.compareTo(SHORT_WAIT_LIMIT) < 0;
    }

    /**
     * Whether the integration tier leaves a pinned park out as a short wait for a JDK lock. Before the VM takes one of its
     * own locks ({@code ObjectLocker}, as to link or load a class), it pins the current virtual thread, so a thread that
     * contends for the lock cannot unmount. A few JDK library locks are taken under a pin too. JDK 25 reports such a
     * wait as freeze result 2 ({@code freeze_pinned_cs}) on a contended monitor enter. Our own {@code synchronized}
     * blocks unmount and record no park. A wait under {@link #SHORT_WAIT_LIMIT} is left out; a longer wait still counts.
     * The result number belongs to JDK 25: a JDK upgrade must check that 2 still means {@code freeze_pinned_cs}.
     */
    public static boolean shortVmLockWait(
            @Nullable String pinnedReason, @Nullable String blockingOperation, Duration duration) {
        return "Freeze or preempt failed (2)".equals(pinnedReason)
                && "Contended monitor enter".equals(blockingOperation)
                && duration.compareTo(SHORT_WAIT_LIMIT) < 0;
    }

    /** Work that may throw, run on a virtual thread. */
    @FunctionalInterface
    public interface Work {
        void run() throws Exception;
    }

    /** The stack of each pinned park while {@code work} ran on a virtual thread. */
    public static List<String> during(Work work) throws Exception {
        List<String> pinned = new CopyOnWriteArrayList<>();
        AtomicReference<@Nullable Exception> failure = new AtomicReference<>();
        try (var events = new RecordingStream()) {
            events.enable("jdk.VirtualThreadPinned")
                    .withThreshold(Duration.ZERO)
                    .withStackTrace();
            events.onEvent("jdk.VirtualThreadPinned", event -> {
                if (!ownedByJdk(event.getStackTrace())) pinned.add(String.valueOf(event.getStackTrace()));
            });
            events.startAsync();
            Thread.ofVirtual()
                    .start(() -> {
                        try {
                            work.run();
                        } catch (Exception e) {
                            failure.set(e);
                        }
                    })
                    .join();
            events.stop();
        }
        Exception thrown = failure.get();
        if (thrown != null) throw thrown;
        return List.copyOf(pinned);
    }

    /**
     * A pinned park that the JDK causes, not the work under test. Only two are left out:
     *
     * <ul>
     *   <li>On Linux, JDK 25 runs its socket sub-pollers as virtual threads, and JFR reports their loop as a pinned park.
     *   <li>The VM registers each new object of a class with a finalizer, Jakarta Mail's {@code Service} among them,
     *       through an upcall into {@code Finalizer.register}. The registration takes the lock of the JDK's finalizer
     *       list, which the finalizer thread also takes. A thread that registers while another thread holds that lock
     *       waits pinned for one insert or removal.
     * </ul>
     *
     * Work that parks pinned in a socket read or a class initializer, or waits for another thread's class initializer,
     * still counts.
     */
    public static boolean ownedByJdk(@Nullable RecordedStackTrace stack) {
        if (stack == null) return false;
        List<RecordedFrame> frames = stack.getFrames();
        return frames.stream().anyMatch(frame -> is(frame, "sun.nio.ch.Poller", "subPollerLoop"))
                || (!frames.isEmpty() && is(frames.getFirst(), "java.lang.ref.Finalizer", "<init>"));
    }

    private static boolean is(RecordedFrame frame, String type, String method) {
        return frame.getMethod().getType().getName().equals(type)
                && frame.getMethod().getName().equals(method);
    }
}

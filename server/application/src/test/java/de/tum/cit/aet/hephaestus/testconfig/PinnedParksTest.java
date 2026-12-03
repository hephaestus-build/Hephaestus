package de.tum.cit.aet.hephaestus.testconfig;

import static org.assertj.core.api.Assertions.assertThat;
import static org.junit.jupiter.api.Assumptions.assumeTrue;

import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import jdk.jfr.consumer.RecordingStream;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

/** Which pinned parks the integration tier counts as the first use of a class. */
@Tag("unit")
class PinnedParksTest {

    private static final String TOMCAT_WAIT =
            "Waited for initialization of org.apache.catalina.core.ApplicationHttpRequest by another thread";

    @Test
    void aShortWaitForALibraryClassInitializerIsLeftOut() {
        assertThat(PinnedParks.shortLibraryInitializationWait(TOMCAT_WAIT, Duration.ofMillis(25)))
                .isTrue();
    }

    @Test
    void aLongWaitForALibraryClassInitializerCounts() {
        // A library initializer that looks a host up or reads a file on another thread keeps the waiter this long.
        assertThat(PinnedParks.shortLibraryInitializationWait(TOMCAT_WAIT, Duration.ofMillis(150)))
                .isFalse();
        assertThat(PinnedParks.shortLibraryInitializationWait(
                        TOMCAT_WAIT, PinnedParks.LIBRARY_INITIALIZATION_WAIT_LIMIT))
                .isFalse();
    }

    @Test
    void aWaitForOneOfOurClassInitializersCounts() {
        assertThat(PinnedParks.shortLibraryInitializationWait(
                        "Waited for initialization of de.tum.cit.aet.hephaestus.notification.email.EmailAdapter by"
                                + " another thread",
                        Duration.ofMillis(25)))
                .isFalse();
    }

    @Test
    void aParkInsideAnInitializerCounts() {
        assertThat(PinnedParks.shortLibraryInitializationWait(
                        "VM call to org.apache.catalina.core.ApplicationHttpRequest.<clinit> on stack",
                        Duration.ofMillis(25)))
                .isFalse();
        assertThat(PinnedParks.shortLibraryInitializationWait(null, Duration.ofMillis(25)))
                .isFalse();
    }

    /** Spins in its initializer without parking, so the threads that race to use it wait for it. */
    private static final class SlowToInitialize {
        static {
            long end = System.nanoTime() + Duration.ofMillis(60).toNanos();
            while (System.nanoTime() < end) {
                Thread.onSpinWait();
            }
        }

        static void use() {}
    }

    @Test
    void theJdkNamesAWaitForAnotherThreadsInitializerAsTheRuleReadsIt() throws Exception {
        // With one carrier the initializing thread finishes before another runs, so the race needs two.
        assumeTrue(Runtime.getRuntime().availableProcessors() >= 2);
        List<String> reasons = new CopyOnWriteArrayList<>();
        try (var events = new RecordingStream()) {
            events.enable("jdk.VirtualThreadPinned").withThreshold(Duration.ZERO);
            events.onEvent("jdk.VirtualThreadPinned", event -> reasons.add(event.getString("pinnedReason")));
            events.startAsync();
            CountDownLatch start = new CountDownLatch(1);
            List<Future<?>> runs = new ArrayList<>();
            try (var threads = Executors.newVirtualThreadPerTaskExecutor()) {
                for (int i = 0; i < 4; i++) {
                    runs.add(threads.submit(() -> {
                        start.await();
                        SlowToInitialize.use();
                        return null;
                    }));
                }
                start.countDown();
            }
            for (Future<?> run : runs) run.get();
            events.stop();
        }
        String ours = "Waited for initialization of " + SlowToInitialize.class.getName() + " by another thread";
        assertThat(reasons).contains(ours);
        // The class is one of ours, so its waiters count however short they are.
        assertThat(PinnedParks.shortLibraryInitializationWait(ours, Duration.ofMillis(1)))
                .isFalse();
    }
}

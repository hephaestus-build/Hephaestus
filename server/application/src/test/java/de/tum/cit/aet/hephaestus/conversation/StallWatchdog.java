package de.tum.cit.aet.hephaestus.conversation;

import de.tum.cit.aet.hephaestus.testconfig.PostgreSQLTestContainer;
import java.lang.management.GarbageCollectorMXBean;
import java.lang.management.ManagementFactory;
import java.util.Arrays;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * PROBE, never merged: while a block runs, dumps the database sessions, the heap and garbage collection, and the
 * application's threads at 20, 60, 120 and 240 s.
 */
final class StallWatchdog implements AutoCloseable {

    private static final Logger log = LoggerFactory.getLogger(StallWatchdog.class);

    private static final long[] DUMP_AT_SECONDS = {20, 60, 120, 240};

    private final CountDownLatch done = new CountDownLatch(1);

    private StallWatchdog(String label) {
        long start = System.nanoTime();
        Thread.ofPlatform().daemon().name("stall-watchdog").start(() -> {
            for (long at : DUMP_AT_SECONDS) {
                long wait = start + at * 1_000_000_000L - System.nanoTime();
                try {
                    if (done.await(Math.max(0, wait), TimeUnit.NANOSECONDS)) return;
                } catch (InterruptedException stopped) {
                    return;
                }
                log.warn("{}", dump(label, at));
            }
        });
    }

    static StallWatchdog start(String label) {
        return new StallWatchdog(label);
    }

    private static String dump(String label, long at) {
        var out = new StringBuilder("STALL-WATCHDOG ")
                .append(label)
                .append(" after ")
                .append(at)
                .append(" s\n");
        try {
            PostgreSQLTestContainer.ownerJdbc()
                    .queryForList("""
                            SELECT pid, state, wait_event_type, wait_event, CAST(now() - xact_start AS text) AS xact_age,
                                   CAST(now() - query_start AS text) AS query_age,
                                   CAST(pg_blocking_pids(pid) AS text) AS blocked_by, left(query, 400) AS query
                            FROM pg_stat_activity
                            WHERE datname = current_database() AND pid <> pg_backend_pid() AND state <> 'idle'
                            """)
                    .forEach(row -> out.append("  db ").append(row).append('\n'));
        } catch (RuntimeException e) {
            out.append("  db read failed: ").append(e).append('\n');
        }
        var memory = ManagementFactory.getMemoryMXBean().getHeapMemoryUsage();
        out.append("  heap used=")
                .append(memory.getUsed() >> 20)
                .append("MiB max=")
                .append(memory.getMax() >> 20)
                .append("MiB\n");
        for (GarbageCollectorMXBean gc : ManagementFactory.getGarbageCollectorMXBeans()) {
            out.append("  gc ")
                    .append(gc.getName())
                    .append(" count=")
                    .append(gc.getCollectionCount())
                    .append(" timeMs=")
                    .append(gc.getCollectionTime())
                    .append('\n');
        }
        Thread.getAllStackTraces().forEach((t, frames) -> {
            if (Arrays.stream(frames).anyMatch(f -> f.getClassName().startsWith("de.tum.cit.aet.hephaestus"))
                    && !t.getName().equals("stall-watchdog")) {
                out.append("  thread ")
                        .append(t.getName())
                        .append(' ')
                        .append(t.getState())
                        .append('\n');
                Arrays.stream(frames)
                        .limit(45)
                        .forEach(f -> out.append("      at ").append(f).append('\n'));
            }
        });
        return out.toString();
    }

    static void took(String label, long startedNanos) {
        log.warn("PROBE {} ms={}", label, (System.nanoTime() - startedNanos) / 1_000_000);
    }

    @Override
    public void close() {
        done.countDown();
    }
}

package de.tum.cit.aet.hephaestus.mentor.conversation;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.Duration;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.function.Consumer;
import org.awaitility.Awaitility;
import org.springframework.jdbc.core.JdbcTemplate;

/**
 * Runs an eraser and a turn's handoff in two threads that meet while the first one holds its locks, in both orders, for
 * the lock-order pairs of {@code docs/contributor/transactions.mdx} § 6. A pair that takes its locks in opposite orders
 * deadlocks or times out, and the round fails. A fence that misses the other side leaves what the round's check finds.
 *
 * <p>Each side is a step that opens its own transactions and calls the {@code hold} it receives once, in its transaction,
 * at the point where it holds the locks of the pair. The side that runs first waits there until the other side waits on a lock or has
 * ended, as PostgreSQL shows it ({@code pg_blocking_pids}); then it goes on and commits.
 */
public final class ConversationErasureInterleavings {

    /** Which side takes its locks first in a round. */
    public enum Order {
        ERASER_FIRST,
        HANDOFF_FIRST
    }

    private static final Duration MEETING = Duration.ofSeconds(30);

    /**
     * Whether another session waits for a lock of this one. The first side asks inside its own transaction, so a wait of
     * another test's session is not taken for the second side's.
     */
    private static final String WAITING = """
            SELECT EXISTS (SELECT 1 FROM pg_locks WHERE NOT granted AND pg_backend_pid() = ANY (pg_blocking_pids(pid)))
            """;

    private ConversationErasureInterleavings() {}

    /**
     * @param jdbc reads whether the second side waits on a lock
     * @param rounds how often each order runs
     * @param eraser the erasure, which calls its hold while it holds the fence and its rows
     * @param handoff the turn's handoff, which calls its hold while it holds its rows
     * @param afterRound checks what both sides left, after both ended
     */
    public static void inBothOrders(
            JdbcTemplate jdbc,
            int rounds,
            Consumer<Runnable> eraser,
            Consumer<Runnable> handoff,
            Consumer<Order> afterRound) {
        for (int round = 0; round < rounds; round++) {
            for (Order order : Order.values()) {
                if (order == Order.ERASER_FIRST) meet(jdbc, eraser, handoff);
                else meet(jdbc, handoff, eraser);
                afterRound.accept(order);
            }
        }
    }

    private static void meet(JdbcTemplate jdbc, Consumer<Runnable> first, Consumer<Runnable> second) {
        var held = new CountDownLatch(1);
        var ended = new AtomicBoolean();
        try (var threads = Executors.newFixedThreadPool(2)) {
            Future<?> firstSide = threads.submit(() -> first.accept(() -> {
                held.countDown();
                // Another thread would ask on another connection, which blocks nobody.
                Awaitility.await()
                        .pollInSameThread()
                        .atMost(MEETING)
                        .until(() -> ended.get() || Boolean.TRUE.equals(jdbc.queryForObject(WAITING, Boolean.class)));
            }));
            Future<?> secondSide = threads.submit(() -> {
                await(held);
                try {
                    second.accept(() -> {});
                } finally {
                    ended.set(true);
                }
            });
            finish(firstSide);
            finish(secondSide);
        }
    }

    private static void await(CountDownLatch latch) {
        try {
            assertThat(latch.await(MEETING.toSeconds(), TimeUnit.SECONDS))
                    .as("the other side reaches the meeting point")
                    .isTrue();
        } catch (InterruptedException interrupted) {
            Thread.currentThread().interrupt();
            throw new IllegalStateException("interrupted while the sides met", interrupted);
        }
    }

    private static void finish(Future<?> side) {
        try {
            side.get(MEETING.toSeconds(), TimeUnit.SECONDS);
        } catch (ExecutionException failed) {
            throw new AssertionError("a side of the pair failed", failed.getCause());
        } catch (InterruptedException interrupted) {
            Thread.currentThread().interrupt();
            throw new IllegalStateException("interrupted while a side ended", interrupted);
        } catch (TimeoutException stuck) {
            throw new AssertionError("a side of the pair did not end: the pair deadlocks", stuck);
        }
    }
}

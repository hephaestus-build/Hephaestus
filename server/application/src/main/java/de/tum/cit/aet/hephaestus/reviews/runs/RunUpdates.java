package de.tum.cit.aet.hephaestus.reviews.runs;

import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import de.tum.cit.aet.hephaestus.platform.tenancy.OrganizationJobs;
import de.tum.cit.aet.hephaestus.reviews.review.ReviewRequestTransactions;
import de.tum.cit.aet.hephaestus.reviews.review.spi.ReviewKind;
import de.tum.cit.aet.hephaestus.reviews.workflows.ReviewWorkflowState;
import de.tum.cit.aet.hephaestus.reviews.workflows.ReviewWorkflows;
import java.io.IOException;
import java.time.Duration;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ArrayBlockingQueue;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.TimeUnit;
import lombok.RequiredArgsConstructor;
import org.jspecify.annotations.Nullable;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.event.TransactionalEventListener;
import org.springframework.web.servlet.mvc.method.annotation.SseEmitter;

/** A signal carries no evidence. Readers fetch the committed journal through the usual access checks. */
@Component
@ConditionalOnServerRole
@RequiredArgsConstructor
class RunUpdates {
    private static final Duration HEARTBEAT = Duration.ofSeconds(15);

    private final ReviewRequestTransactions transactions;
    private final RunReaders readers;
    private final ReviewRunRepository runs;
    private final ReviewTargetRepository targets;
    private final ReviewWorkflows workflows;
    private final Set<Subscription> subscriptions = ConcurrentHashMap.newKeySet();

    record Change(long workspaceId, UUID run) {}

    private record Subscription(Change key, ArrayBlockingQueue<Boolean> wake) {}

    private record Cursor(
            long position, long closed, boolean ended, boolean stopping, String status, String availability) {}

    @TransactionalEventListener
    @Transactional(propagation = Propagation.NOT_SUPPORTED)
    public void changed(Change change) {
        for (var subscription : subscriptions)
            if (subscription.key().equals(change)) subscription.wake().offer(true);
    }

    private Cursor current(RunHistory.Reader reader, UUID run) {
        long ws = reader.workspace();
        return transactions.writeOfWorkspace(ws, () -> {
            var review = readers.require(reader, run);
            var row = runs.findByWorkspaceIdAndRunId(ws, run).orElseThrow();
            long closed = review.getKind() == ReviewKind.TRIAL
                    ? targets.findByWorkspaceIdAndReviewIdOrderById(ws, review.getId()).stream()
                            .filter(t -> run.equals(t.getRunId()) && t.getClosedAt() != null)
                            .count()
                    : workflows.of(ws, review.getId()).stream()
                            .filter(workflow -> workflow.state() != ReviewWorkflowState.OPEN)
                            .count();
            return new Cursor(
                    row.getLastPosition(),
                    closed,
                    row.getEndedAt() != null,
                    review.isCancelRequested(),
                    review.getStatus().name(),
                    readers.availability(reader, run, review));
        });
    }

    SseEmitter subscribe(RunHistory.Reader reader, UUID run) {
        return subscribe(reader, run, HEARTBEAT);
    }

    SseEmitter subscribe(RunHistory.Reader reader, UUID run, Duration heartbeat) {
        readers.requireOpen(reader, run);
        var stream = new SseEmitter(300_000L);
        var subscription = new Subscription(new Change(reader.workspace(), run), new ArrayBlockingQueue<>(1));
        subscriptions.add(subscription);
        Runnable remove = () -> {
            subscriptions.remove(subscription);
            subscription.wake().offer(false);
        };
        stream.onCompletion(remove);
        stream.onTimeout(remove);
        stream.onError(error -> remove.run());
        Thread.startVirtualThread(OrganizationJobs.capture(() -> {
            try {
                @Nullable Cursor previous = null;
                long asked = System.nanoTime();
                while (subscriptions.contains(subscription)) {
                    // A busy run signals often, so its signals do not each ask the tool of the work.
                    if (System.nanoTime() - asked >= heartbeat.toNanos()) {
                        readers.requireOpen(reader, run);
                        asked = System.nanoTime();
                    }
                    var cursor = current(reader, run);
                    if (!cursor.equals(previous)) {
                        stream.send(SseEmitter.event()
                                .name("changed")
                                .id(Long.toString(cursor.position()))
                                .data("refresh"));
                        previous = cursor;
                    } else stream.send(SseEmitter.event().comment("keepalive"));
                    // The access heartbeat also catches missed signals and writes from another replica.
                    subscription.wake().poll(heartbeat.toMillis(), TimeUnit.MILLISECONDS);
                }
            } catch (InterruptedException interrupted) {
                Thread.currentThread().interrupt();
                stream.complete();
            } catch (IOException | RuntimeException closed) {
                stream.complete();
            } finally {
                remove.run();
            }
        }));
        return stream;
    }
}

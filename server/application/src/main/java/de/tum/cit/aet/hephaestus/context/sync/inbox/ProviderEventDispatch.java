package de.tum.cit.aet.hephaestus.context.sync.inbox;

import de.tum.cit.aet.hephaestus.context.connections.contract.Event;
import de.tum.cit.aet.hephaestus.context.connections.contract.EventHandler;
import de.tum.cit.aet.hephaestus.context.connections.contract.EventSteps;
import de.tum.cit.aet.hephaestus.context.connections.contract.Unanswered;
import de.tum.cit.aet.hephaestus.context.connections.integrations.VerifiedJson;
import de.tum.cit.aet.hephaestus.platform.persistence.TransactionCallbacks;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import de.tum.cit.aet.hephaestus.platform.tenancy.OrganizationJobs;
import java.time.Instant;
import java.util.List;
import java.util.OptionalLong;
import org.jspecify.annotations.Nullable;
import org.springframework.stereotype.Service;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * Write-step claims join business transactions; the handling of an event holds no transaction across provider calls.
 * A step that an attempt committed stays committed, so a retry or a replay of the event skips it.
 */
@Service
@ConditionalOnServerRole
public class ProviderEventDispatch {
    private static final int MAX_STEP_LENGTH = 200;

    // A handler can span transactions. Its helper threads must not inherit the right to claim a step.
    private static final ThreadLocal<@Nullable Context> CURRENT = new ThreadLocal<>();

    private record Context(
            ProviderEventDispatch inbox,
            long eventId,
            int leaseEpoch,
            EventTypeKey handler,
            ProviderEvent stored,
            boolean isLastCounted,
            DispatchStatus status)
            implements EventSteps {

        @Override
        public boolean claimEvent() {
            return claim("handler." + handler.kind() + "." + handler.eventType());
        }

        @Override
        public boolean claim(String step) {
            requireCurrent();
            if (!TransactionSynchronizationManager.isActualTransactionActive()) {
                throw new IllegalStateException("An inbox step must share its business transaction");
            }
            if (step.isBlank() || step.length() > MAX_STEP_LENGTH) {
                throw new IllegalArgumentException("An inbox step needs a name of at most 200 characters");
            }
            try {
                return inbox.store.claimStep(eventId, leaseEpoch, step);
            } catch (RuntimeException failure) {
                throw rejected(this, failure);
            }
        }

        @Override
        public boolean completed(String step) {
            requireCurrent();
            return Boolean.TRUE.equals(inbox.transactions.execute(ignored -> inbox.store.hasStep(eventId, step)));
        }

        @Override
        public Instant eventReceipt() {
            return stored.receivedAt();
        }

        @Override
        public boolean isTooLateToRespond() {
            requireCurrent();
            // After an outage of this length the event would be a failed event.
            var limit = inbox.properties.retry().transientWindow();
            // Only a replay makes an event younger than its receipt, so most events need no query.
            if (stored.receivedAt().plus(limit).isAfter(Instant.now())) return false;
            return Boolean.TRUE.equals(inbox.transactions.execute(ignored -> inbox.store.isOlderThan(eventId, limit)));
        }

        @Override
        public void unanswered(Unanswered reason) {
            requireCurrent();
            status.unanswered = reason;
        }

        @SuppressWarnings("ReferenceEquality") // An equal record can be another attempt.
        private void requireCurrent() {
            if (CURRENT.get() != this) throw new IllegalStateException("The event is not handled on this thread");
        }
    }

    private static final class DispatchStatus {
        private @Nullable RuntimeException rejectedWrite;
        private boolean erasedByHandler;
        private @Nullable Unanswered unanswered;
    }

    private final ProviderEventStore store;
    private final TransactionTemplate transactions;
    private final ProviderEventConsumerProperties properties;

    public ProviderEventDispatch(
            ProviderEventStore store, TransactionTemplate transactions, ProviderEventConsumerProperties properties) {
        this.store = store;
        this.transactions = transactions;
        this.properties = properties;
    }

    private static RejectedWriteException rejected(Context context, RuntimeException failure) {
        context.status().rejectedWrite = failure;
        return new RejectedWriteException(failure);
    }

    // Installed for every write transaction on the dispatch thread, including REQUIRES_NEW natural-key upserts.
    // A named step prevents deletion early while allowing renewal. Every writer checks the epoch again at commit.
    static void fenceTransaction() {
        Context context = CURRENT.get();
        if (context != null) {
            TransactionSynchronizationManager.registerSynchronization(new WriteFence(context));
        }
    }

    private static final class WriteFence implements TransactionSynchronization {
        private final Context context;
        private boolean fenced;

        private WriteFence(Context context) {
            this.context = context;
        }

        @Override
        public void beforeCommit(boolean readOnly) {
            if (!readOnly && !fenced) {
                try {
                    context.inbox().store.fenceStep(context.eventId(), context.leaseEpoch());
                } catch (RuntimeException failure) {
                    throw rejected(context, failure);
                }
            }
        }
    }

    /** Whether a stored event is handled on this thread. */
    static boolean isHandling() {
        return CURRENT.get() != null;
    }

    /** The id of the event that is handled on this thread. */
    static OptionalLong handledEvent() {
        Context context = CURRENT.get();
        return context == null ? OptionalLong.empty() : OptionalLong.of(context.eventId());
    }

    static boolean isTooLateToRespond() {
        Context context = CURRENT.get();
        return context != null && context.isTooLateToRespond();
    }

    static void erasedByHandler(List<ProviderEventRepository.ErasedRow> erased) {
        Context context = CURRENT.get();
        if (context == null) return;
        var current =
                erased.stream().filter(row -> row.getId() == context.eventId()).findFirst();
        if (current.isEmpty()) return;
        var row = current.get();
        if (row.getState() != ProviderEventState.LEASED || row.getLeaseEpoch() != context.leaseEpoch()) {
            throw rejected(context, new ProviderEventFenceException(ProviderEventFenceException.Reason.LEASE_LOST));
        }
        // DELETE locked and returned the same lease in this transaction. It remains fenced through commit.
        for (var synchronization : TransactionSynchronizationManager.getSynchronizations()) {
            if (synchronization instanceof WriteFence fence) fence.fenced = true;
        }
        TransactionCallbacks.afterCommit(() -> context.status().erasedByHandler = true);
    }

    record Outcome(
            EventHandler handler,
            boolean handled,
            boolean erased,
            @Nullable Unanswered unanswered) {}

    /** Runs the handler for a proved event with its lease fence. */
    Outcome dispatch(ProviderEventStore.Claimed claimed, EventHandler handler, Event.@Nullable Connection connection) {
        if (TransactionSynchronizationManager.isActualTransactionActive()) {
            throw new IllegalStateException("An event cannot hold a transaction across handler preparation");
        }
        var context = new Context(
                this,
                claimed.id(),
                claimed.leaseEpoch(),
                ProviderEventHandlerRegistry.keyOf(handler),
                claimed.event(),
                properties.retry().isLastCountedAttempt(claimed.failures()),
                new DispatchStatus());
        Context previous = CURRENT.get();
        CURRENT.set(context);
        boolean handled = false;
        try {
            Long workspace = claimed.workspaceId();
            handled = workspace == null
                    ? handle(handler, context, null, connection)
                    : OrganizationJobs.workspace(workspace).call(() -> handle(handler, context, workspace, connection));
        } catch (RejectedWriteException refused) {
            // The check below also catches a handler that contained the refusal.
            if (context.status().rejectedWrite == null) throw refused;
        } finally {
            if (previous == null) CURRENT.remove();
            else CURRENT.set(previous);
        }
        RuntimeException rejected = context.status().rejectedWrite;
        if (rejected != null) throw rejected;
        return new Outcome(handler, handled, context.status().erasedByHandler, context.status().unanswered);
    }

    private static boolean handle(
            EventHandler handler, Context context, @Nullable Long workspaceId, Event.@Nullable Connection connection) {
        var event = new Event(
                context.handler().kind().path(),
                context.handler().eventType(),
                workspaceId,
                context.stored().receivedAt(),
                connection instanceof VerifiedJson verified
                        ? verified.content()
                        : context.stored().contentAsText(),
                connection,
                context.stored().details().connectionId());
        return switch (handler.handle(event, context)) {
            case EventHandler.Answer.Done() -> true;
            case EventHandler.Answer.Skipped() -> false;
            case EventHandler.Answer.Unreadable(var failure) -> throw PayloadParsingException.reported(failure);
        };
    }
}

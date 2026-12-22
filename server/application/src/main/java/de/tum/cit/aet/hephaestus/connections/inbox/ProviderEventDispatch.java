package de.tum.cit.aet.hephaestus.connections.inbox;

import de.tum.cit.aet.hephaestus.connections.provider.DeliveryInbox;
import de.tum.cit.aet.hephaestus.connections.provider.dispatch.DeliveryScope;
import de.tum.cit.aet.hephaestus.platform.persistence.TransactionCallbacks;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import java.time.Instant;
import java.util.List;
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

    private record Context(
            ProviderEventDispatch inbox,
            long eventId,
            int leaseEpoch,
            Instant receivedAt,
            boolean lastCountedAttempt,
            DispatchStatus status)
            implements DeliveryInbox {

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
        @SuppressWarnings(
                "ReferenceEquality") // A record equals another one with the same values, but this asks for this
                                     // delivery.
        public boolean isDispatching() {
            return DeliveryInbox.current() == this;
        }

        @Override
        public Instant receivedAtOr(Instant fallback) {
            requireCurrent();
            return receivedAt;
        }

        @Override
        public boolean isLastCountedAttempt() {
            requireCurrent();
            return lastCountedAttempt;
        }

        private void requireCurrent() {
            if (!isDispatching()) throw new IllegalStateException("The delivery is not active on this thread");
        }
    }

    private static final class DispatchStatus {
        private @Nullable RuntimeException rejectedWrite;
        private boolean erasedByHandler;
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
        if (DeliveryInbox.current() instanceof Context context) {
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

    static void erasedByHandler(List<ProviderEventRepository.ErasedRow> erased) {
        if (!(DeliveryInbox.current() instanceof Context context)) return;
        var current =
                erased.stream().filter(row -> row.getId() == context.eventId()).findFirst();
        if (current.isEmpty()) return;
        var row = current.get();
        if (!"LEASED".equals(row.getState()) || row.getLeaseEpoch() != context.leaseEpoch()) {
            throw rejected(context, new ProviderEventFenceException(ProviderEventFenceException.Reason.LEASE_LOST));
        }
        // DELETE locked and returned the same lease in this transaction. It remains fenced through commit.
        for (var synchronization : TransactionSynchronizationManager.getSynchronizations()) {
            if (synchronization instanceof WriteFence fence) fence.fenced = true;
        }
        TransactionCallbacks.afterCommit(() -> context.status().erasedByHandler = true);
    }

    /** Runs one claimed event and returns whether its handler committed the deletion of its own event row. */
    public boolean dispatch(ProviderEventStore.Claimed claimed, Runnable work) {
        return dispatch(
                claimed.id(),
                claimed.leaseEpoch(),
                claimed.event().receivedAt(),
                properties.poison().isLastCountedAttempt(claimed.failures()),
                work);
    }

    public boolean dispatch(long eventId, int leaseEpoch, Instant receivedAt, Runnable work) {
        return dispatch(eventId, leaseEpoch, receivedAt, false, work);
    }

    private boolean dispatch(
            long eventId, int leaseEpoch, Instant receivedAt, boolean lastCountedAttempt, Runnable work) {
        if (TransactionSynchronizationManager.isActualTransactionActive()) {
            throw new IllegalStateException("An event cannot hold a transaction across handler preparation");
        }
        Context context = new Context(this, eventId, leaseEpoch, receivedAt, lastCountedAttempt, new DispatchStatus());
        try {
            DeliveryScope.run(context, work);
        } catch (RejectedWriteException refused) {
            // The check below also catches a handler that contained the refusal.
            if (context.status().rejectedWrite == null) throw refused;
        }
        RuntimeException rejected = context.status().rejectedWrite;
        if (rejected != null) throw rejected;
        return context.status().erasedByHandler;
    }
}

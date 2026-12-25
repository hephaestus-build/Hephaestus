package de.tum.cit.aet.hephaestus.connections.inbox;

import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import de.tum.cit.aet.hephaestus.testconfig.PassThroughTransactionTemplate;
import java.time.Instant;
import java.util.function.Consumer;
import java.util.stream.Stream;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import tools.jackson.databind.json.JsonMapper;

/** Runs an adapter inside dispatch with a step that the inbox rejects. No database or Spring context is started. */
public final class RejectedInboxWrite {
    /** For {@code @MethodSource}: {@link #refusals()}. */
    public static final String REFUSALS = "de.tum.cit.aet.hephaestus.connections.inbox.RejectedInboxWrite#refusals";

    private RejectedInboxWrite() {}

    /** A lost lease, and a busy lease row, which is a {@code DataAccessException} like a handler's own failed write. */
    static Stream<RuntimeException> refusals() {
        return Stream.of(
                new ProviderEventFenceException(ProviderEventFenceException.Reason.LEASE_LOST),
                new ProviderEventBusyException(ProviderEventBusyException.Reason.LEASE_ROW));
    }

    public static void during(RuntimeException rejected, Consumer<EventAttempt> work) {
        var store = mock(ProviderEventStore.class);
        when(store.claimStep(anyLong(), anyInt(), anyString())).thenThrow(rejected);
        var inbox = new ProviderEventDispatch(
                store,
                new PassThroughTransactionTemplate(),
                JsonMapper.shared(),
                ProviderEventConsumerPropertiesFixture.defaults());
        StoredEventHandling.dispatch(inbox, 1, 1, Instant.EPOCH, attempt -> {
            boolean previous = TransactionSynchronizationManager.isActualTransactionActive();
            TransactionSynchronizationManager.setActualTransactionActive(true);
            try {
                work.accept(attempt);
            } finally {
                TransactionSynchronizationManager.setActualTransactionActive(previous);
            }
        });
    }
}

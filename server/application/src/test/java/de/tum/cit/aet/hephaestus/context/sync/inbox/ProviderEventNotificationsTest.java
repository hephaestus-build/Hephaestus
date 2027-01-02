package de.tum.cit.aet.hephaestus.context.sync.inbox;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.verifyNoMoreInteractions;
import static org.mockito.Mockito.when;

import de.tum.cit.aet.hephaestus.organizations.workspaces.spi.WorkspaceLocks;
import de.tum.cit.aet.hephaestus.platform.privacy.spi.PersonDataCopyFence;
import de.tum.cit.aet.hephaestus.platform.testmode.EvaluationObservations;
import de.tum.cit.aet.hephaestus.testconfig.BaseUnitTest;
import java.util.List;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import tools.jackson.databind.ObjectMapper;

class ProviderEventNotificationsTest extends BaseUnitTest {
    private final ProviderEventRepository events = mock(ProviderEventRepository.class);
    private final EvaluationObservations observer = mock(EvaluationObservations.class);
    private final ProviderEventNotifications notifications =
            new ProviderEventNotifications(new ProviderEventEvaluationWork(events, observer, mock(InboxOwners.class)));

    @AfterEach
    void clearTransaction() {
        TransactionSynchronizationManager.clear();
    }

    @Test
    void shouldReportOnlyTheCommittedOutcomeWithoutWakingIdleClaimers() {
        var store = new ProviderEventStore(
                events,
                mock(ObjectMapper.class),
                notifications,
                mock(PersonDataCopyFence.class),
                new ProviderEventSubjects(List.of()),
                mock(WorkspaceLocks.class),
                mock(InboxOwners.class));
        var claimer = mock(Runnable.class);
        notifications.subscribe(claimer);
        when(events.complete(41L, 2, null)).thenReturn(1);
        TransactionSynchronizationManager.initSynchronization();

        assertThat(store.complete(41L, 1)).isFalse();
        assertThat(TransactionSynchronizationManager.getSynchronizations()).isEmpty();
        assertThat(store.complete(41L, 2)).isTrue();
        verifyNoInteractions(observer, claimer);
        TransactionSynchronizationManager.getSynchronizations().forEach(TransactionSynchronization::afterCommit);
        verify(observer).changed();
        verifyNoInteractions(claimer);
    }

    @Test
    void shouldWakeBothObserversWhenAQueuedDeliveryCommits() {
        var claimer = mock(Runnable.class);
        notifications.subscribe(claimer);
        TransactionSynchronizationManager.initSynchronization();
        notifications.queuedAfterCommit();
        verifyNoInteractions(observer, claimer);
        TransactionSynchronizationManager.getSynchronizations().forEach(TransactionSynchronization::afterCommit);
        verify(observer).changed();
        verify(claimer).run();
    }

    @Test
    void shouldKeepAnUnfinishedCallVisibleUntilTheFailingHandlerReturns() {
        var call = mock(EvaluationObservations.Call.class);
        when(observer.beginCall(EvaluationObservations.CallKind.PROVIDER_EVENT, "41"))
                .thenReturn(call);
        var failure = new IllegalStateException("handler failed");
        assertThatThrownBy(() -> notifications.process(41L, () -> {
                    verify(observer).beginCall(EvaluationObservations.CallKind.PROVIDER_EVENT, "41");
                    verifyNoInteractions(call);
                    throw failure;
                }))
                .isSameAs(failure);
        verify(call).close();
        verifyNoMoreInteractions(observer);
    }
}

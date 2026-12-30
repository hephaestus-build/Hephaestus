package de.tum.cit.aet.hephaestus.reviews.review;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.verifyNoMoreInteractions;
import static org.mockito.Mockito.when;

import de.tum.cit.aet.hephaestus.accounts.privacy.spi.OwnerScope;
import de.tum.cit.aet.hephaestus.aimodels.runtime.RuntimeClient;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionStatus;
import tools.jackson.databind.node.JsonNodeFactory;

@Tag("unit")
class CalibrationCleanupTest {
    @Test
    void shouldQueueOnlyTheDeletedCaptureUnderItsExistingAccountScope() {
        var events = mock(ApplicationEventPublisher.class);
        var cases = mock(SavedCaseRepository.class);
        var client = mock(RuntimeClient.class);
        var cleanup = new CalibrationCleanup(
                mock(OwnerScope.class), cases, client, events, mock(PlatformTransactionManager.class));
        var capture = UUID.randomUUID();
        var session = UUID.randomUUID();
        when(cases.findSessionIdsOfCase(7, 3, capture)).thenReturn(List.of(session));
        cleanup.capture(7, 3, capture);
        verify(events).publishEvent(new CalibrationCleanup.Removed(7, 3, session));
        verifyNoMoreInteractions(events);
        verify(cases).findSessionIdsOfCase(7, 3, capture);
        verifyNoMoreInteractions(cases);
        verifyNoInteractions(client);
    }

    @Test
    void shouldEraseACaseLessSessionOnlyAfterItsWorkspacePurgeCommits() {
        var owners = mock(OwnerScope.class);
        var cases = mock(SavedCaseRepository.class);
        var events = mock(ApplicationEventPublisher.class);
        var client = mock(RuntimeClient.class);
        var transactions = mock(PlatformTransactionManager.class);
        when(transactions.getTransaction(any())).thenReturn(mock(TransactionStatus.class));
        var cleanup = new CalibrationCleanup(owners, cases, client, events, transactions);
        var id = UUID.randomUUID();
        when(cases.findOwners())
                .thenReturn(List.of(new SavedCaseRepository.Owner(8, 3), new SavedCaseRepository.Owner(7, 3)));
        when(cases.findSessionIds(7, 3, true)).thenReturn(List.of(id));
        cleanup.workspace(7, false);
        verifyNoInteractions(events);
        cleanup.workspace(7, true);
        var event = new CalibrationCleanup.Removed(7, 3, id);
        verify(events).publishEvent(event);
        verifyNoMoreInteractions(events);
        when(cases.existsSession(7, 3, id)).thenReturn(true, false);
        cleanup.deliver(event);
        verifyNoInteractions(client);
        var reply = JsonNodeFactory.instance.objectNode().put("ok", true);
        reply.putObject("value").put("state", "canceled");
        when(client.post(
                        eq("control"),
                        eq(7L),
                        eq("calibration:" + id),
                        eq("system"),
                        eq(1L),
                        eq("OPERATIONAL"),
                        eq(id + "/erase"),
                        any()))
                .thenReturn(reply);
        cleanup.deliver(event);
        verify(client)
                .post(
                        eq("control"),
                        eq(7L),
                        eq("calibration:" + id),
                        eq("system"),
                        eq(1L),
                        eq("OPERATIONAL"),
                        eq(id + "/erase"),
                        any());
    }
}

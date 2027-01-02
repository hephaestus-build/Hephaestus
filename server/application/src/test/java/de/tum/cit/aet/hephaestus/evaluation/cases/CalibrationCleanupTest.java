package de.tum.cit.aet.hephaestus.evaluation.cases;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.verifyNoMoreInteractions;
import static org.mockito.Mockito.when;

import de.tum.cit.aet.hephaestus.context.evidence.CaseEvidence;
import de.tum.cit.aet.hephaestus.platform.privacy.spi.OwnerScope;
import de.tum.cit.aet.hephaestus.platform.runtime.RuntimeClient;
import de.tum.cit.aet.hephaestus.reviews.runs.CalibrationSessions;
import java.time.Instant;
import java.util.List;
import java.util.Optional;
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
        var sessions = mock(CalibrationSessions.class);
        var client = mock(RuntimeClient.class);
        var evidence = mock(CaseEvidence.Removal.class);
        var cleanup = new CalibrationCleanup(
                mock(OwnerScope.class),
                cases,
                sessions,
                client,
                evidence,
                events,
                mock(PlatformTransactionManager.class));
        var savedCase = UUID.randomUUID();
        var session = UUID.randomUUID();
        when(sessions.findConversationIdsOfCase(7, 3, savedCase)).thenReturn(List.of(session));
        when(cases.findCase(7, 3, savedCase))
                .thenReturn(Optional.of(
                        new SavedCaseRepository.CaseRow(savedCase, 7, 3, 4, "a", Instant.EPOCH, Instant.EPOCH, "{}")));
        cleanup.deleting(7, 3, savedCase);
        verify(events).publishEvent(new CalibrationCleanup.Removed(7, 3, session));
        var removed = new CalibrationCleanup.CaseRemoved(7, savedCase, 4);
        verify(events).publishEvent(removed);
        verifyNoMoreInteractions(events);
        verify(sessions).findConversationIdsOfCase(7, 3, savedCase);
        verify(cases).findCase(7, 3, savedCase);
        verifyNoMoreInteractions(cases, sessions);
        verifyNoInteractions(client, evidence);
        cleanup.remove(removed);
        verify(evidence).removeCase(7, savedCase, 4);
    }

    @Test
    void shouldEraseACaseLessSessionOnlyAfterItsWorkspacePurgeCommits() {
        var owners = mock(OwnerScope.class);
        var cases = mock(SavedCaseRepository.class);
        var sessions = mock(CalibrationSessions.class);
        var events = mock(ApplicationEventPublisher.class);
        var client = mock(RuntimeClient.class);
        var transactions = mock(PlatformTransactionManager.class);
        when(transactions.getTransaction(any())).thenReturn(mock(TransactionStatus.class));
        var cleanup = new CalibrationCleanup(
                owners, cases, sessions, client, mock(CaseEvidence.Removal.class), events, transactions);
        var id = UUID.randomUUID();
        when(cases.findOwners())
                .thenReturn(List.of(new SavedCaseRepository.Owner(8, 3), new SavedCaseRepository.Owner(7, 3)));
        when(sessions.findConversationIds(7, 3, true)).thenReturn(List.of(id));
        cleanup.workspace(7, false);
        verifyNoInteractions(events);
        cleanup.workspace(7, true);
        var event = new CalibrationCleanup.Removed(7, 3, id);
        verify(events).publishEvent(event);
        verifyNoMoreInteractions(events);
        when(sessions.existsSession(7, 3, id)).thenReturn(true, false);
        cleanup.deliver(event);
        verifyNoInteractions(client);
        var reply = JsonNodeFactory.instance.objectNode().put("ok", true);
        reply.putObject("value").put("state", "canceled");
        when(client.post(eq("control"), eq(7L), eq("calibration:" + id), eq("system"), eq(id + "/erase"), any()))
                .thenReturn(reply);
        cleanup.deliver(event);
        verify(client).post(eq("control"), eq(7L), eq("calibration:" + id), eq("system"), eq(id + "/erase"), any());
    }
}

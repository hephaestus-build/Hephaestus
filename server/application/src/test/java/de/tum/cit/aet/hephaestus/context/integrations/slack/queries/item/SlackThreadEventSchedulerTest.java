package de.tum.cit.aet.hephaestus.context.integrations.slack.queries.item;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.inOrder;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import de.tum.cit.aet.hephaestus.accounts.identities.spi.IntegrationKind;
import de.tum.cit.aet.hephaestus.context.connections.connection.ConnectionLocks;
import de.tum.cit.aet.hephaestus.context.connections.integrations.EventType;
import de.tum.cit.aet.hephaestus.context.connections.integrations.WorkspaceConnectionRef;
import de.tum.cit.aet.hephaestus.context.entities.items.ItemIndexService;
import de.tum.cit.aet.hephaestus.context.entities.items.chat.item.ThreadCandidate;
import de.tum.cit.aet.hephaestus.context.entities.items.chat.item.ThreadEvents;
import de.tum.cit.aet.hephaestus.context.entities.items.spi.FoundBy;
import de.tum.cit.aet.hephaestus.context.entities.items.spi.ItemCaptureCode;
import de.tum.cit.aet.hephaestus.context.entities.items.spi.ItemCaptureException;
import de.tum.cit.aet.hephaestus.context.entities.items.spi.ItemEventInput;
import de.tum.cit.aet.hephaestus.context.entities.items.spi.ItemKind;
import de.tum.cit.aet.hephaestus.context.entities.items.spi.ItemRef;
import de.tum.cit.aet.hephaestus.context.entities.items.spi.ItemSnapshot;
import de.tum.cit.aet.hephaestus.context.entities.items.spi.ItemVersion;
import de.tum.cit.aet.hephaestus.context.integrations.slack.entities.domain.SlackChannelLocks;
import de.tum.cit.aet.hephaestus.context.integrations.slack.entities.domain.SlackMonitoredChannel;
import de.tum.cit.aet.hephaestus.context.integrations.slack.entities.domain.SlackThreadRepository;
import de.tum.cit.aet.hephaestus.context.integrations.slack.entities.thread.SlackThreadCandidateSource;
import de.tum.cit.aet.hephaestus.organizations.workspaces.contract.Workspaces;
import de.tum.cit.aet.hephaestus.organizations.workspaces.spi.WorkspaceLocks;
import de.tum.cit.aet.hephaestus.platform.runtime.RuntimeRole;
import de.tum.cit.aet.hephaestus.platform.tenancy.OrganizationJobs;
import de.tum.cit.aet.hephaestus.testconfig.BaseUnitTest;
import de.tum.cit.aet.hephaestus.testconfig.ItemFixtures;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;
import org.springframework.dao.DataAccessResourceFailureException;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionStatus;
import org.springframework.transaction.support.TransactionTemplate;

class SlackThreadEventSchedulerTest extends BaseUnitTest {
    private static final Instant NOW = Instant.parse("2026-10-14T12:00:00Z");
    private final Workspaces directory = mock(Workspaces.class);
    private final SlackThreadCandidateSource candidates = mock(SlackThreadCandidateSource.class);
    private final WorkspaceLocks workspaces = mock(WorkspaceLocks.class);
    private final ConnectionLocks connections = mock(ConnectionLocks.class);
    private final SlackChannelLocks channels = mock(SlackChannelLocks.class);
    private final ThreadItemSource source = mock(ThreadItemSource.class);
    private final ItemIndexService items = mock(ItemIndexService.class);
    private final PlatformTransactionManager manager = mock(PlatformTransactionManager.class);
    private final ItemRef item = new ItemRef(7L, 41L, ThreadEvents.THREAD, 21L);
    private final ItemVersion version = new ItemVersion("frozen-version", null);

    private SlackThreadEventScheduler scheduler() {
        return new SlackThreadEventScheduler(
                directory,
                candidates,
                workspaces,
                connections,
                channels,
                source,
                items,
                new TransactionTemplate(manager),
                Clock.fixed(NOW, ZoneOffset.UTC));
    }

    private ItemSnapshot snapshot(ItemVersion frozen) {
        return ItemFixtures.snapshot(item, Map.of())
                .version(frozen)
                .integration(new WorkspaceConnectionRef(IntegrationKind.SLACK, 7L, "T1", 21L))
                .label(ItemFixtures.label()
                        .itemId(41L)
                        .title("Thread")
                        .noun("thread")
                        .container("Channel")
                        .integration(IntegrationKind.SLACK)
                        .build())
                .build();
    }

    @Test
    void settledThreadRecordsOneFrozenEventWithoutMovingItsWatermarkOrCloningParticipantReviews() {
        String last = (NOW.getEpochSecond() - 1200) + ".000000";
        var candidate = new ThreadCandidate(
                7L, 19L, 21L, "T1", "C1", "Channel", "1690000000.000000", last, null, List.of(55L, 56L));
        when(directory.idsOfOrganization()).thenReturn(List.of(7L));
        when(candidates.settledCandidates(7L, 4)).thenReturn(List.of(candidate));
        when(candidates.liveTurnCount(7L, "T1", "C1", candidate.threadTs())).thenReturn(4L);
        when(candidates.liveTurnCountSince(7L, "T1", "C1", candidate.threadTs(), null))
                .thenReturn(4L);
        when(manager.getTransaction(any())).thenAnswer(call -> {
            assertThat(OrganizationJobs.currentWorkspace()).contains(candidate.workspaceId());
            return mock(TransactionStatus.class);
        });
        when(candidates.itemId(7L, 19L)).thenReturn(Optional.of(41L));
        when(connections.shareActive(7L, 21L)).thenReturn(true);
        when(channels.hold(7L, "C1")).thenReturn(Optional.of(mock(SlackMonitoredChannel.class)));
        when(source.pin(item, null)).thenReturn(snapshot(version));
        assertThat(scheduler().sweepNow()).isEqualTo(1);
        var captured = ArgumentCaptor.forClass(ItemEventInput.class);
        verify(items).record(captured.capture());
        assertThat(captured.getValue().occurredAt()).isNull();
        assertThat(captured.getValue().workspaceId()).isEqualTo(7L);
        assertThat(captured.getValue().itemId()).isEqualTo(41L);
        assertThat(captured.getValue().itemVersion()).isEqualTo("frozen-version");
        assertThat(captured.getValue().name()).isEqualTo(EventType.SETTLED);
        assertThat(captured.getValue().foundBy()).isEqualTo(FoundBy.SYNC);
        assertThat(captured.getValue().requestedById()).isNull();
        var order = inOrder(workspaces, connections, channels, candidates, source);
        order.verify(workspaces).holdForErasure(List.of(7L));
        order.verify(connections).shareActive(7L, 21L);
        order.verify(channels).hold(7L, "C1");
        order.verify(candidates).itemId(7L, 19L);
        order.verify(source).pin(item, null);
    }

    @Test
    void shouldRecordTheOtherThreadsWhenOneThreadCannotBeRead() {
        String last = (NOW.getEpochSecond() - 1200) + ".000000";
        var poisoned =
                new ThreadCandidate(8L, 20L, 22L, "T2", "C2", "Channel", "1680000000.000000", last, null, List.of(57L));
        var healthy = new ThreadCandidate(
                7L, 19L, 21L, "T1", "C1", "Channel", "1690000000.000000", last, null, List.of(55L, 56L));
        when(directory.idsOfOrganization()).thenReturn(List.of(8L, 7L));
        when(candidates.settledCandidates(8L, 4)).thenReturn(List.of(poisoned));
        when(candidates.settledCandidates(7L, 4)).thenReturn(List.of(healthy));
        when(candidates.liveTurnCount(8L, "T2", "C2", poisoned.threadTs()))
                .thenThrow(new IllegalStateException("unreadable thread"));
        when(candidates.liveTurnCount(7L, "T1", "C1", healthy.threadTs())).thenReturn(4L);
        when(candidates.liveTurnCountSince(7L, "T1", "C1", healthy.threadTs(), null))
                .thenReturn(4L);
        when(manager.getTransaction(any())).thenReturn(mock(TransactionStatus.class));
        when(candidates.itemId(7L, 19L)).thenReturn(Optional.of(41L));
        when(connections.shareActive(7L, 21L)).thenReturn(true);
        when(channels.hold(7L, "C1")).thenReturn(Optional.of(mock(SlackMonitoredChannel.class)));
        when(source.pin(item, null)).thenReturn(snapshot(version));

        assertThat(scheduler().sweepNow()).isEqualTo(1);

        var captured = ArgumentCaptor.forClass(ItemEventInput.class);
        verify(items).record(captured.capture());
        assertThat(captured.getValue().workspaceId()).isEqualTo(7L);
        assertThat(captured.getValue().itemId()).isEqualTo(41L);
    }

    @Test
    void shouldStopThePassWhenTheDatabaseIsUnavailable() {
        String last = (NOW.getEpochSecond() - 1200) + ".000000";
        var first =
                new ThreadCandidate(8L, 20L, 22L, "T2", "C2", "Channel", "1680000000.000000", last, null, List.of(57L));
        var second = new ThreadCandidate(
                7L, 19L, 21L, "T1", "C1", "Channel", "1690000000.000000", last, null, List.of(55L, 56L));
        when(directory.idsOfOrganization()).thenReturn(List.of(8L, 7L));
        when(candidates.settledCandidates(8L, 4)).thenReturn(List.of(first));
        when(candidates.settledCandidates(7L, 4)).thenReturn(List.of(second));
        when(candidates.liveTurnCount(8L, "T2", "C2", first.threadTs()))
                .thenThrow(new DataAccessResourceFailureException("database unavailable"));

        assertThatThrownBy(() -> scheduler().sweepNow()).isInstanceOf(DataAccessResourceFailureException.class);

        verify(candidates, never()).liveTurnCount(7L, "T1", "C1", second.threadTs());
    }

    @Test
    void aThreadWhoseConsentEndedRecordsNoEvent() {
        String last = (NOW.getEpochSecond() - 1200) + ".000000";
        var candidate = new ThreadCandidate(
                7L, 19L, 21L, "T1", "C1", "Channel", "1690000000.000000", last, null, List.of(55L, 56L));
        when(directory.idsOfOrganization()).thenReturn(List.of(7L));
        when(candidates.settledCandidates(7L, 4)).thenReturn(List.of(candidate));
        when(candidates.liveTurnCount(7L, "T1", "C1", candidate.threadTs())).thenReturn(4L);
        when(candidates.liveTurnCountSince(7L, "T1", "C1", candidate.threadTs(), null))
                .thenReturn(4L);
        var status = mock(TransactionStatus.class);
        when(manager.getTransaction(any())).thenReturn(status);
        when(candidates.itemId(7L, 19L)).thenReturn(Optional.of(41L));
        when(connections.shareActive(7L, 21L)).thenReturn(true);
        when(channels.hold(7L, "C1")).thenReturn(Optional.of(mock(SlackMonitoredChannel.class)));
        when(source.pin(item, null))
                .thenThrow(new ItemCaptureException(ItemCaptureCode.CONSENT_WITHHELD, "Consent ended"));
        assertThat(scheduler().sweepNow()).isZero();
        verify(items, never()).record(any());
        verify(status).setRollbackOnly();
    }

    @Test
    void shouldReadAThreadOnlyWhileItHoldsItsChannel() {
        String last = (NOW.getEpochSecond() - 1200) + ".000000";
        var candidate = new ThreadCandidate(
                7L, 19L, 21L, "T1", "C1", "Channel", "1690000000.000000", last, null, List.of(55L, 56L));
        when(directory.idsOfOrganization()).thenReturn(List.of(7L));
        when(candidates.settledCandidates(7L, 4)).thenReturn(List.of(candidate));
        when(candidates.liveTurnCount(7L, "T1", "C1", candidate.threadTs())).thenReturn(4L);
        when(candidates.liveTurnCountSince(7L, "T1", "C1", candidate.threadTs(), null))
                .thenReturn(4L);
        when(manager.getTransaction(any())).thenReturn(mock(TransactionStatus.class));
        when(connections.shareActive(7L, 21L)).thenReturn(true);
        when(channels.hold(7L, "C1")).thenReturn(Optional.empty());

        assertThat(scheduler().sweepNow()).isZero();

        verifyNoInteractions(source, items);
    }

    @Test
    void shouldWriteNothingWhenTheConnectionEnded() {
        String last = (NOW.getEpochSecond() - 1200) + ".000000";
        var candidate = new ThreadCandidate(
                7L, 19L, 21L, "T1", "C1", "Channel", "1690000000.000000", last, null, List.of(55L, 56L));
        when(directory.idsOfOrganization()).thenReturn(List.of(7L));
        when(candidates.settledCandidates(7L, 4)).thenReturn(List.of(candidate));
        when(candidates.liveTurnCount(7L, "T1", "C1", candidate.threadTs())).thenReturn(4L);
        when(candidates.liveTurnCountSince(7L, "T1", "C1", candidate.threadTs(), null))
                .thenReturn(4L);
        when(manager.getTransaction(any())).thenReturn(mock(TransactionStatus.class));
        when(connections.shareActive(7L, 21L)).thenReturn(false);

        assertThat(scheduler().sweepNow()).isZero();

        verifyNoInteractions(channels, source, items);
    }

    @Test
    void shouldIgnoreAnotherKindBeforeReadingTheThreadWithTheSameId() {
        var threads = mock(SlackThreadRepository.class);
        var watermark = new SlackThreadReviewWatermark(threads, source, candidates);
        watermark.reviewed(new ItemRef(7L, 41L, new ItemKind("scm.issue"), null), version);
        verifyNoInteractions(threads, source, candidates);
    }

    @Test
    void shouldNotCreateASchedulerWhenConversationIngestIsDisabled() {
        new ApplicationContextRunner()
                .withUserConfiguration(SlackThreadEventScheduler.class, SlackThreadReviewWatermark.class)
                .withPropertyValues(
                        RuntimeRole.SERVER_PROPERTY + "=true",
                        "hephaestus.integration.slack.enabled=true",
                        "hephaestus.integration.slack.channel-messages.enabled=false")
                .run(context -> {
                    assertThat(context).hasNotFailed();
                    assertThat(context).doesNotHaveBean(SlackThreadEventScheduler.class);
                    assertThat(context).doesNotHaveBean(SlackThreadReviewWatermark.class);
                });
    }
}

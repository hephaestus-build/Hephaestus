package de.tum.cit.aet.hephaestus.work.activity;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyList;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.inOrder;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import de.tum.cit.aet.hephaestus.testconfig.BaseUnitTest;
import de.tum.cit.aet.hephaestus.workspaces.WorkspaceActorSelector;
import de.tum.cit.aet.hephaestus.workspaces.WorkspaceRepository;
import de.tum.cit.aet.hephaestus.workspaces.WorkspaceSummaryFixtures;
import io.micrometer.core.instrument.MeterRegistry;
import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentMatchers;
import org.mockito.Mock;
import org.mockito.Mockito;
import org.springframework.dao.TransientDataAccessResourceException;

class ActivityEventServiceTest extends BaseUnitTest {

    @Mock
    private ActivityEventRepository eventRepository;

    @Mock
    private WorkspaceRepository workspaceRepository;

    private MeterRegistry meterRegistry;
    private ActivityEventService service;

    private final ActivityPersonWriteAdmission admission = Mockito.mock(ActivityPersonWriteAdmission.class);
    private final ActivityLedgerRepository ledger = Mockito.mock(ActivityLedgerRepository.class);
    private final WorkspaceActorSelector actors = Mockito.mock(WorkspaceActorSelector.class);

    @BeforeEach
    void setUp() {
        meterRegistry = new SimpleMeterRegistry();
        Mockito.lenient().when(admission.holdActor(ArgumentMatchers.anyLong())).thenReturn(true);
        service = new ActivityEventService(
                eventRepository,
                WorkspaceSummaryFixtures.summaries(workspaceRepository),
                meterRegistry,
                admission,
                ledger,
                actors);
    }

    /** A corrected comment's facts move to its author when the fence admits them (#6206). */
    @Test
    void reattributeCommentMovesTheFactsToAnAdmittedAuthor() {
        when(eventRepository.moveTargetEvents("review_comment", 40L, 300L)).thenReturn(2);

        assertThat(service.reattributeComment(ActivityTargetType.REVIEW_COMMENT, 40L, 300L))
                .isEqualTo(2);

        verify(eventRepository, never()).deleteTargetEvents(anyString(), anyLong());
    }

    /**
     * An author whom the fence refuses, as an erased one, or no author at all, keeps no fact: the facts are deleted,
     * never moved (#6206).
     */
    @Test
    void reattributeCommentDeletesTheFactsWhenTheAuthorIsRefusedOrNobody() {
        when(admission.holdActor(300L)).thenReturn(false);
        when(eventRepository.deleteTargetEvents("issue_comment", 10L)).thenReturn(2);

        assertThat(service.reattributeComment(ActivityTargetType.ISSUE_COMMENT, 10L, 300L))
                .isEqualTo(2);
        service.reattributeComment(ActivityTargetType.ISSUE_COMMENT, 10L, null);

        verify(eventRepository, Mockito.times(2)).deleteTargetEvents("issue_comment", 10L);
        verify(eventRepository, never()).moveTargetEvents(anyString(), anyLong(), anyLong());
    }

    @Test
    void backfillAdmitsTheWholeBatchBeforeUpdatingOnlyPermittedAuthors() {
        when(eventRepository.unresolvedCommitAuthors(200L)).thenReturn(List.of(42L, 84L));
        when(admission.holdActors(List.of(42L, 84L))).thenReturn(List.of(84L));
        when(eventRepository.backfillCommitActors(200L, List.of(84L))).thenReturn(3);
        assertThat(service.backfillCommitActors(200L)).isEqualTo(3);
        var order = inOrder(admission, eventRepository);
        order.verify(eventRepository).unresolvedCommitAuthors(200L);
        order.verify(admission).holdActors(List.of(42L, 84L));
        order.verify(eventRepository).backfillCommitActors(200L, List.of(84L));
    }

    @Test
    void backfillDoesNotUpdateAnEntirelySuppressedBatch() {
        when(eventRepository.unresolvedCommitAuthors(200L)).thenReturn(List.of(42L));
        when(admission.holdActors(List.of(42L))).thenReturn(List.of());
        assertThat(service.backfillCommitActors(200L)).isZero();
        verify(eventRepository, never()).backfillCommitActors(anyLong(), anyList());
    }

    @Test
    void record_success_savesEvent() {
        when(workspaceRepository.existsById(1L)).thenReturn(true);
        when(eventRepository.insertIfAbsent(
                        any(UUID.class),
                        anyString(),
                        anyString(),
                        any(Instant.class),
                        any(),
                        eq(1L),
                        any(),
                        anyString(),
                        anyLong()))
                .thenReturn(1);

        boolean result = service.record(
                1L,
                ActivityEventType.PULL_REQUEST_OPENED,
                Instant.now(),
                null,
                null,
                ActivityTargetType.PULL_REQUEST,
                100L);

        assertThat(result).isTrue();
        verify(eventRepository)
                .insertIfAbsent(
                        any(UUID.class),
                        anyString(),
                        anyString(),
                        any(Instant.class),
                        any(),
                        eq(1L),
                        any(),
                        anyString(),
                        anyLong());
        assertThat(meterRegistry.counter("activity.events.recorded").count()).isEqualTo(1.0);
    }

    @Test
    void shouldStoreTheActorAndRepositoryIdsItIsGiven() {
        when(actors.connectedProviderId(1L)).thenReturn(Optional.of(5L));
        when(ledger.isMonitored(1L, 3L, 5L)).thenReturn(true);
        when(workspaceRepository.existsById(1L)).thenReturn(true);
        when(eventRepository.insertIfAbsent(
                        any(UUID.class),
                        anyString(),
                        anyString(),
                        any(Instant.class),
                        eq(7L),
                        eq(1L),
                        eq(3L),
                        anyString(),
                        anyLong()))
                .thenReturn(1);

        boolean result = service.record(
                1L,
                ActivityEventType.PULL_REQUEST_OPENED,
                Instant.now(),
                7L,
                3L,
                ActivityTargetType.PULL_REQUEST,
                100L);

        assertThat(result).isTrue();
        verify(admission).holdActor(7L);
    }

    @Test
    void shouldNotRecordAnEventWhoseActorCannotBeHeldForWriting() {
        when(actors.connectedProviderId(1L)).thenReturn(Optional.of(5L));
        when(ledger.isMonitored(1L, 3L, 5L)).thenReturn(true);
        when(admission.holdActor(7L)).thenReturn(false);

        boolean result = service.record(
                1L,
                ActivityEventType.PULL_REQUEST_OPENED,
                Instant.now(),
                7L,
                3L,
                ActivityTargetType.PULL_REQUEST,
                100L);

        assertThat(result).isFalse();
        verifyNoInteractions(eventRepository);
    }

    @Test
    void record_duplicate_returnsFalse() {
        when(workspaceRepository.existsById(1L)).thenReturn(true);
        when(eventRepository.insertIfAbsent(
                        any(UUID.class),
                        anyString(),
                        anyString(),
                        any(Instant.class),
                        any(),
                        eq(1L),
                        any(),
                        anyString(),
                        anyLong()))
                .thenReturn(0);

        boolean result = service.record(
                1L,
                ActivityEventType.PULL_REQUEST_OPENED,
                Instant.now(),
                null,
                null,
                ActivityTargetType.PULL_REQUEST,
                100L);

        assertThat(result).isFalse();
        assertThat(meterRegistry.counter("activity.events.recorded").count()).isEqualTo(0.0);
        assertThat(meterRegistry.counter("activity.events.duplicate").count()).isEqualTo(1.0);
    }

    @Test
    void record_workspaceNotFound_returnsFalse() {
        when(workspaceRepository.existsById(999L)).thenReturn(false);

        boolean result = service.record(
                999L,
                ActivityEventType.PULL_REQUEST_OPENED,
                Instant.now(),
                null,
                null,
                ActivityTargetType.PULL_REQUEST,
                100L);

        assertThat(result).isFalse();
        verifyNoInteractions(eventRepository);
    }

    @Test
    void shouldCountAndRefuseAnActInARepositoryThatTheWorkspaceDoesNotFollow() {
        when(actors.connectedProviderId(1L)).thenReturn(Optional.of(5L));
        when(ledger.isMonitored(1L, 3L, 5L)).thenReturn(false);

        assertThat(recordWithItsChange()).isFalse();

        verifyNoInteractions(eventRepository, admission);
        assertThat(meterRegistry.counter("activity.events.failed").count()).isEqualTo(1.0);
    }

    @Test
    void shouldCountAFailedWriteAndLetItFailTheChange() {
        var failure = new TransientDataAccessResourceException("database unavailable");
        when(actors.connectedProviderId(1L)).thenThrow(failure);

        assertThatThrownBy(this::recordWithItsChange).isSameAs(failure);

        assertThat(meterRegistry.counter("activity.events.failed").count()).isEqualTo(1.0);
    }

    private boolean recordWithItsChange() {
        return service.record(
                1L,
                ActivityEventType.PULL_REQUEST_MERGED,
                Instant.now(),
                7L,
                3L,
                ActivityTargetType.PULL_REQUEST,
                100L);
    }
}

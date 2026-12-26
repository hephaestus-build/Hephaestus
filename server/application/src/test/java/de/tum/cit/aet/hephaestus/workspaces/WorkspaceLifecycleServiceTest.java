package de.tum.cit.aet.hephaestus.workspaces;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.inOrder;
import static org.mockito.Mockito.lenient;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import de.tum.cit.aet.hephaestus.accounts.audit.spi.PersonalSpaceAuditErasure;
import de.tum.cit.aet.hephaestus.accounts.auditlog.AuditLog;
import de.tum.cit.aet.hephaestus.accounts.privacy.spi.PrivacyJournalKind;
import de.tum.cit.aet.hephaestus.accounts.privacy.spi.WorkspacePurgeAdmission;
import de.tum.cit.aet.hephaestus.testconfig.BaseUnitTest;
import de.tum.cit.aet.hephaestus.testconfig.RecordingPrivacyJournal;
import de.tum.cit.aet.hephaestus.workspaces.Membership.WorkspaceRole;
import de.tum.cit.aet.hephaestus.workspaces.Workspace.WorkspaceStatus;
import de.tum.cit.aet.hephaestus.workspaces.context.WorkspaceContext;
import de.tum.cit.aet.hephaestus.workspaces.exception.InsufficientWorkspacePermissionsException;
import de.tum.cit.aet.hephaestus.workspaces.exception.WorkspaceLifecycleViolationException;
import de.tum.cit.aet.hephaestus.workspaces.spi.WorkspaceProviderResourceCleanup;
import de.tum.cit.aet.hephaestus.workspaces.spi.WorkspacePurgeContributor;
import de.tum.cit.aet.hephaestus.workspaces.spi.WorkspacePurgeGuard;
import java.sql.SQLException;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;
import org.junit.jupiter.params.provider.NullSource;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.dao.CannotAcquireLockException;
import org.springframework.transaction.PlatformTransactionManager;

/**
 * What a purge and a resume of a workspace do: a purge leaves one privacy fact and keeps the pause until it is complete.
 * A purge that PostgreSQL rolls back to end a deadlock runs again.
 */
class WorkspaceLifecycleServiceTest extends BaseUnitTest {

    private static final long OWNER = 11L;

    private final WorkspaceRepository workspaces = mock(WorkspaceRepository.class);
    private final MembershipRepository memberships = mock(MembershipRepository.class);
    private final WorkspacePurgeAdmission admission = mock(WorkspacePurgeAdmission.class);
    private final ApplicationEventPublisher events = mock(ApplicationEventPublisher.class);
    private final RecordingPrivacyJournal journal = new RecordingPrivacyJournal();
    private final Workspace workspace = new Workspace();

    @BeforeEach
    void storeTheWorkspace() {
        workspace.setId(7L);
        workspace.setWorkspaceSlug("purged-workspace");
        lenient()
                .when(workspaces.findByWorkspaceSlugForUpdate("purged-workspace"))
                .thenReturn(Optional.of(workspace));
        lenient().when(workspaces.findByWorkspaceSlug("purged-workspace")).thenReturn(Optional.of(workspace));
        lenient().when(workspaces.findById(7L)).thenReturn(Optional.of(workspace));
        lenient().when(workspaces.findByIdForUpdate(7L)).thenReturn(Optional.of(workspace));
        lenient().when(workspaces.save(workspace)).thenReturn(workspace);
        lenient().when(memberships.findStandingRole(7L, OWNER)).thenReturn(Optional.of(WorkspaceRole.OWNER));
    }

    @Test
    void shouldRecordTheWorkspacePurgeOnceWhenThePurgeIsRepeated() {
        var service = service(List.of(), List.of());

        service.purgeWorkspace("purged-workspace");
        service.purgeWorkspace("purged-workspace");

        var order = inOrder(admission, memberships);
        order.verify(admission).admitWorkspacePurge(7L);
        order.verify(memberships).deleteAllByWorkspaceId(7L);
        order.verifyNoMoreInteractions();
        assertThat(workspace.getStatus()).isEqualTo(WorkspaceStatus.PURGED);
        assertThat(journal.facts())
                .containsExactly(new RecordingPrivacyJournal.Fact(
                        PrivacyJournalKind.WORKSPACE_PURGED, Map.of("workspaceId", 7L)));
    }

    /** The removal of the connection ends the provider's pause. A server that stops there must find no active workspace. */
    @Test
    void shouldKeepTheWorkspaceSuspendedWhenTheRemovalAtTheProviderEndsTheProvidersPause() {
        workspace.suspendByProvider();
        var during = new ArrayList<WorkspaceStatus>();
        var service = service(List.of(), List.of((workspaceId, stillRemoving) -> {
            workspace.resumeByProvider();
            during.add(workspace.getStatus());
        }));

        service.purgeWorkspace(WorkspaceContext.fromWorkspace(workspace, Set.of(), null), OWNER);

        assertThat(during).containsExactly(WorkspaceStatus.SUSPENDED);
        assertThat(workspace.getStatus()).isEqualTo(WorkspaceStatus.PURGED);
    }

    @Test
    void shouldLeaveOnlyTheProvidersPauseWhenTheRemovalIsRefusedBeforeItStarts() {
        workspace.suspendByProvider();
        WorkspacePurgeGuard refuses = workspaceId -> {
            throw new WorkspaceLifecycleViolationException("A review still runs.");
        };
        var service = service(List.of(refuses), List.of());

        assertThatThrownBy(
                        () -> service.purgeWorkspace(WorkspaceContext.fromWorkspace(workspace, Set.of(), null), OWNER))
                .isInstanceOf(WorkspaceLifecycleViolationException.class);

        workspace.resumeByProvider();
        assertThat(workspace.getStatus()).isEqualTo(WorkspaceStatus.ACTIVE);
    }

    /** An error that no code catches stands for the end of the server: nothing after it runs. */
    @Test
    void shouldFinishTheOwnersDeletionLaterWhenItsServerStoppedInTheMiddle() {
        var running = new AtomicBoolean();
        var service = service(List.of(), List.of((workspaceId, stillRemoving) -> {
            if (!running.getAndSet(true)) throw new ServerStopped();
        }));
        var started = Instant.now();

        assertThatThrownBy(
                        () -> service.purgeWorkspace(WorkspaceContext.fromWorkspace(workspace, Set.of(), null), OWNER))
                .isInstanceOf(ServerStopped.class);

        assertThat(workspace.getStatus())
                .as("nobody works in a workspace that is about to go")
                .isEqualTo(WorkspaceStatus.SUSPENDED);
        assertThat(service.finishStoppedDeletion(7L, started))
                .as("a deletion that can still run")
                .isFalse();
        assertThat(service.finishStoppedDeletion(7L, Instant.now().plusSeconds(1)))
                .isTrue();
        assertThat(workspace.getStatus()).isEqualTo(WorkspaceStatus.PURGED);
    }

    @Test
    void shouldAnswerThatAFailedDeletionIsNotDoneAndThenFinishIt() {
        var running = new AtomicBoolean();
        var service = service(List.of(), List.of((workspaceId, stillRemoving) -> {
            if (!running.getAndSet(true)) throw new IllegalStateException("The lock was not free.");
        }));

        assertThat(service.purgeWorkspace(WorkspaceContext.fromWorkspace(workspace, Set.of(), null), OWNER))
                .isFalse();
        assertThat(journal.facts())
                .as("a restore before the end of the deletion must not lose the request")
                .containsExactly(new RecordingPrivacyJournal.Fact(
                        PrivacyJournalKind.WORKSPACE_DELETION_REQUESTED, Map.of("workspaceId", 7L)));

        assertThat(service.finishStoppedDeletion(7L, Instant.now().plusSeconds(1)))
                .isTrue();
        assertThat(workspace.getStatus()).isEqualTo(WorkspaceStatus.PURGED);
    }

    /** The deletion may have removed connections, so a closed workspace cannot be kept any more. */
    @Test
    void shouldRefuseToKeepAClosedWorkspaceWhoseDeletionRuns() {
        var confirmed = Instant.parse("2026-12-23T00:00:00Z");
        workspace.close();
        workspace.scheduleErasure(confirmed);
        var context = WorkspaceContext.fromWorkspace(workspace, Set.of(), null);
        var service = service(List.of(), List.of((workspaceId, stillRemoving) -> {
            throw new IllegalStateException("The provider did not answer.");
        }));
        assertThat(service.purgeWorkspace(context, OWNER)).isFalse();

        assertThatThrownBy(() -> service.cancelErasure(context))
                .isInstanceOf(WorkspaceLifecycleViolationException.class)
                .hasMessageContaining("finishing the deletion");
        assertThatThrownBy(() -> service.scheduleErasure(context))
                .isInstanceOf(WorkspaceLifecycleViolationException.class);

        assertThat(workspace.getEraseAfter()).isEqualTo(confirmed.plus(Workspace.ERASURE_GRACE));
    }

    /** What a member adds after a resume would go with the workspace. */
    @Test
    void shouldRefuseToResumeAWorkspaceWhoseDeletionRuns() {
        workspace.suspendByProvider();
        var service = service(List.of(), List.of((workspaceId, stillRemoving) -> {
            throw new IllegalStateException("The provider did not answer.");
        }));
        assertThat(service.purgeWorkspace(WorkspaceContext.fromWorkspace(workspace, Set.of(), null), OWNER))
                .isFalse();

        assertThat(workspace.resumeByProvider()).isFalse();
        assertThatThrownBy(() -> service.resumeWorkspace("purged-workspace"))
                .isInstanceOf(WorkspaceLifecycleViolationException.class)
                .hasMessageContaining("finishing the deletion");

        assertThat(workspace.getStatus()).isEqualTo(WorkspaceStatus.SUSPENDED);
    }

    /** A refusal would say that the workspace stays, but the job erases it. */
    @Test
    void shouldNotRefuseARepeatedDeletionWhileWorkRuns() {
        var context = WorkspaceContext.fromWorkspace(workspace, Set.of(), null);
        var reviewRuns = new AtomicBoolean();
        WorkspacePurgeGuard guard = workspaceId -> {
            if (reviewRuns.get()) throw new WorkspaceLifecycleViolationException("A review runs.");
        };
        var service = service(List.of(guard), List.of((workspaceId, stillRemoving) -> {
            throw new IllegalStateException("The provider did not answer.");
        }));
        assertThat(service.purgeWorkspace(context, OWNER)).isFalse();
        reviewRuns.set(true);

        assertThat(service.purgeWorkspace(context, OWNER)).isFalse();

        assertThat(journal.confirmed())
                .as("the owner gets no answer before the recovery record is safe")
                .containsExactly(new RecordingPrivacyJournal.Fact(
                        PrivacyJournalKind.WORKSPACE_DELETION_REQUESTED, Map.of("workspaceId", 7L)));
    }

    /** The overdue gauge measures from this time, so an owner who tries again must not reset it. */
    @Test
    void shouldKeepTheTimeOfTheFirstRequestWhenTheOwnerDeletesAgain() {
        var context = WorkspaceContext.fromWorkspace(workspace, Set.of(), null);
        var service = service(List.of(), List.of((workspaceId, stillRemoving) -> {
            throw new IllegalStateException("The provider did not answer.");
        }));
        assertThat(service.purgeWorkspace(context, OWNER)).isFalse();
        var first = workspace.getDeletionRequestedAt();

        assertThat(service.purgeWorkspace(context, OWNER)).isFalse();

        assertThat(first).isNotNull();
        assertThat(workspace.getDeletionRequestedAt()).isSameAs(first);
        assertThat(journal.facts()).hasSize(1);
    }

    @ParameterizedTest
    @EnumSource(names = {"ADMIN", "MEMBER"})
    @NullSource
    void shouldKeepTheWorkspaceWhenThePersonWhoDeletesItIsNoOwner(@Nullable WorkspaceRole role) {
        when(memberships.findStandingRole(7L, OWNER)).thenReturn(Optional.ofNullable(role));
        // A guard can start a check when it refuses, so no guard is asked.
        WorkspacePurgeGuard refuses = workspaceId -> {
            throw new WorkspaceLifecycleViolationException("A review runs.");
        };
        var service = service(List.of(refuses), List.of());

        assertThatThrownBy(
                        () -> service.purgeWorkspace(WorkspaceContext.fromWorkspace(workspace, Set.of(), null), OWNER))
                .isInstanceOf(InsufficientWorkspacePermissionsException.class);

        assertThat(workspace.getDeletionRequestedAt()).isNull();
        assertThat(workspace.getStatus()).isEqualTo(WorkspaceStatus.ACTIVE);
        assertThat(journal.facts()).isEmpty();
    }

    /** The first request was allowed, so the deletion ends whoever asks again. */
    @Test
    void shouldFinishARepeatedDeletionWhenThePersonIsNoLongerAnOwner() {
        var context = WorkspaceContext.fromWorkspace(workspace, Set.of(), null);
        var providerAnswers = new AtomicBoolean();
        var service = service(List.of(), List.of((workspaceId, stillRemoving) -> {
            if (!providerAnswers.get()) throw new IllegalStateException("The provider did not answer.");
        }));
        assertThat(service.purgeWorkspace(context, OWNER)).isFalse();
        lenient().when(memberships.findStandingRole(7L, OWNER)).thenReturn(Optional.of(WorkspaceRole.MEMBER));
        providerAnswers.set(true);

        assertThat(service.purgeWorkspace(context, OWNER)).isTrue();

        assertThat(workspace.getStatus()).isEqualTo(WorkspaceStatus.PURGED);
    }

    /** The refusal says that the workspace stays, so nothing may erase it later. */
    @Test
    void shouldNotFinishADeletionThatWasRefusedAtTheStart() {
        WorkspacePurgeGuard refuses = workspaceId -> {
            throw new WorkspaceLifecycleViolationException("A review runs.");
        };
        var service = service(List.of(refuses), List.of());

        assertThatThrownBy(
                        () -> service.purgeWorkspace(WorkspaceContext.fromWorkspace(workspace, Set.of(), null), OWNER))
                .hasMessage("A review runs.");

        assertThat(service.finishStoppedDeletion(7L, Instant.now().plusSeconds(1)))
                .isFalse();
        assertThat(workspace.getStatus()).isEqualTo(WorkspaceStatus.ACTIVE);
    }

    private static final class ServerStopped extends Error {
        private static final long serialVersionUID = 1L;
    }

    /** An admin's pause would keep the workspace suspended after a new installation reopens it. */
    @Test
    void shouldAddNoPauseToAClosedWorkspaceWhenItsErasureStarts() {
        workspace.close();
        workspace.scheduleErasure(Instant.now().minus(Workspace.ERASURE_GRACE).minusSeconds(1));
        var suspendedAfterReopening = new ArrayList<Boolean>();
        var service = service(List.of(), List.of((workspaceId, stillRemoving) -> {
            workspace.reopen();
            suspendedAfterReopening.add(workspace.getStatus() == WorkspaceStatus.SUSPENDED);
        }));

        assertThat(service.eraseClosedWorkspace(7L, Instant.now())).isFalse();

        assertThat(suspendedAfterReopening).containsExactly(false);
    }

    @Test
    @ExtendWith(OutputCaptureExtension.class)
    void shouldPurgeAgainWhenPostgresRollsThePurgeBackToEndADeadlock(CapturedOutput output) {
        var attempts = new AtomicInteger();
        var service = service(List.of(), List.of(failingOnce(attempts, "40P01")), List.of());

        service.purgeWorkspace(WorkspaceContext.fromWorkspace(workspace, Set.of(), null), OWNER);

        assertThat(workspace.getStatus()).isEqualTo(WorkspaceStatus.PURGED);
        assertThat(attempts).hasValue(2);
        // SlackChannelRemovalLockOrderIntegrationTest checks that this line is absent.
        assertThat(output.getAll()).containsOnlyOnce("Workspace purge repeats");
    }

    @Test
    void shouldEraseAClosedWorkspaceAgainWhenPostgresRollsItsPurgeBackToEndADeadlock() {
        var attempts = new AtomicInteger();
        var confirmed = Instant.parse("2026-12-23T00:00:00Z");
        workspace.close();
        workspace.scheduleErasure(confirmed);
        var service = service(List.of(), List.of(failingOnce(attempts, "40P01")), List.of());

        assertThat(service.eraseClosedWorkspace(7L, confirmed.plus(Workspace.ERASURE_GRACE)))
                .isTrue();

        assertThat(workspace.getStatus()).isEqualTo(WorkspaceStatus.PURGED);
        assertThat(attempts).hasValue(2);
    }

    @Test
    void shouldNotPurgeAgainAfterALockTimeout() {
        var attempts = new AtomicInteger();
        var service = service(List.of(), List.of(failingOnce(attempts, "55P03")), List.of());

        assertThat(service.purgeWorkspace(WorkspaceContext.fromWorkspace(workspace, Set.of(), null), OWNER))
                .isFalse();

        assertThat(attempts).hasValue(1);
    }

    /** A cleanup owner whose first deletion fails with this SQLState. */
    private static WorkspacePurgeContributor failingOnce(AtomicInteger attempts, String sqlState) {
        var contributor = mock(WorkspacePurgeContributor.class);
        doAnswer(call -> {
                    if (attempts.incrementAndGet() == 1)
                        throw new CannotAcquireLockException("lock", new SQLException("refused", sqlState));
                    return null;
                })
                .when(contributor)
                .deleteWorkspaceData(7L);
        return contributor;
    }

    @Test
    void shouldAnnounceAResumeOnlyWhenItEndsAPause() {
        var service = service(List.of(), List.of());

        service.resumeWorkspace("purged-workspace");
        verify(events, never()).publishEvent(any(Object.class));

        service.suspendWorkspace("purged-workspace");
        service.resumeWorkspace("purged-workspace");
        verify(events).publishEvent(new WorkspaceResumedEvent(7L));
    }

    private WorkspaceLifecycleService service(
            List<WorkspacePurgeGuard> purgeGuards, List<WorkspaceProviderResourceCleanup> removals) {
        return service(purgeGuards, List.of(), removals);
    }

    private WorkspaceLifecycleService service(
            List<WorkspacePurgeGuard> purgeGuards,
            List<WorkspacePurgeContributor> contributors,
            List<WorkspaceProviderResourceCleanup> removals) {
        return new WorkspaceLifecycleService(
                workspaces,
                memberships,
                new WorkspaceDataPurge(admission, contributors, memberships),
                mock(WorkspaceStoppedRepositories.class),
                mock(WorkspaceSlugService.class),
                purgeGuards,
                new WorkspaceResumption(List.of(), events),
                removals,
                mock(PlatformTransactionManager.class),
                mock(AuditLog.class),
                mock(PersonalSpaceAuditErasure.class),
                journal);
    }
}

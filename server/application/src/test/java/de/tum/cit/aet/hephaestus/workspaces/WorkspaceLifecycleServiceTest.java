package de.tum.cit.aet.hephaestus.workspaces;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.inOrder;
import static org.mockito.Mockito.lenient;
import static org.mockito.Mockito.mock;

import de.tum.cit.aet.hephaestus.accounts.audit.spi.ConfigAuditPort;
import de.tum.cit.aet.hephaestus.accounts.privacy.spi.PrivacyJournalKind;
import de.tum.cit.aet.hephaestus.accounts.privacy.spi.WorkspacePurgeAdmission;
import de.tum.cit.aet.hephaestus.testconfig.BaseUnitTest;
import de.tum.cit.aet.hephaestus.testconfig.RecordingPrivacyJournal;
import de.tum.cit.aet.hephaestus.workspaces.Workspace.WorkspaceStatus;
import de.tum.cit.aet.hephaestus.workspaces.context.WorkspaceContext;
import de.tum.cit.aet.hephaestus.workspaces.exception.WorkspaceLifecycleViolationException;
import de.tum.cit.aet.hephaestus.workspaces.spi.WorkspaceProviderResourceCleanup;
import de.tum.cit.aet.hephaestus.workspaces.spi.WorkspacePurgeGuard;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.transaction.PlatformTransactionManager;

/** What a workspace purge leaves: one privacy fact, and a pause that stays until the purge is complete. */
class WorkspaceLifecycleServiceTest extends BaseUnitTest {

    private final WorkspaceRepository workspaces = mock(WorkspaceRepository.class);
    private final MembershipRepository memberships = mock(MembershipRepository.class);
    private final WorkspacePurgeAdmission admission = mock(WorkspacePurgeAdmission.class);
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

        service.purgeWorkspace(WorkspaceContext.fromWorkspace(workspace, Set.of(), null));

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

        assertThatThrownBy(() -> service.purgeWorkspace(WorkspaceContext.fromWorkspace(workspace, Set.of(), null)))
                .isInstanceOf(WorkspaceLifecycleViolationException.class);

        workspace.resumeByProvider();
        assertThat(workspace.getStatus()).isEqualTo(WorkspaceStatus.ACTIVE);
    }

    /** An admin's pause would keep the workspace suspended after a new installation reopens it. */
    @Test
    void shouldAddNoPauseToAClosedWorkspaceWhenItsRemovalStarts() {
        workspace.close();
        var suspendedAfterReopening = new ArrayList<Boolean>();
        var service = service(List.of(), List.of((workspaceId, stillRemoving) -> {
            workspace.reopen();
            suspendedAfterReopening.add(workspace.getStatus() == WorkspaceStatus.SUSPENDED);
        }));

        service.purgeWorkspace(WorkspaceContext.fromWorkspace(workspace, Set.of(), null));

        assertThat(suspendedAfterReopening).containsExactly(false);
    }

    private WorkspaceLifecycleService service(
            List<WorkspacePurgeGuard> purgeGuards, List<WorkspaceProviderResourceCleanup> removals) {
        return new WorkspaceLifecycleService(
                workspaces,
                memberships,
                mock(WorkspaceStoppedRepositories.class),
                mock(WorkspaceSlugService.class),
                purgeGuards,
                List.of(),
                List.of(),
                removals,
                mock(PlatformTransactionManager.class),
                mock(ConfigAuditPort.class),
                journal,
                admission);
    }
}

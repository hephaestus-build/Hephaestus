package de.tum.cit.aet.hephaestus.context.connections.notices;

import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import de.tum.cit.aet.hephaestus.organizations.workspaces.WorkspaceSummaryFixtures;
import de.tum.cit.aet.hephaestus.organizations.workspaces.contract.WorkspaceFacts;
import de.tum.cit.aet.hephaestus.organizations.workspaces.contract.Workspaces;
import de.tum.cit.aet.hephaestus.testconfig.BaseUnitTest;
import java.util.List;
import org.junit.jupiter.api.Test;

class NoticeUpdatesTest extends BaseUnitTest {
    @Test
    void shouldFinishOtherWorkspacesAndFailThePublicationForRetry() {
        var notices = mock(ConnectionNotices.class);
        var workspaces = mock(Workspaces.class);
        var updates = new NoticeUpdates(notices, workspaces, mock());
        when(workspaces.active())
                .thenReturn(List.of(
                        WorkspaceSummaryFixtures.team(1L),
                        WorkspaceSummaryFixtures.team(2L),
                        new WorkspaceFacts(3L, "personal", "Personal", true, WorkspaceFacts.State.ACTIVE)));
        doThrow(new IllegalStateException("Unavailable")).when(notices).refresh(1L);

        assertThatThrownBy(() -> updates.reconcile(new NoticeUpdates.CheckDue()))
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("1");
        verify(notices).refresh(2L);
        verify(notices, never()).refresh(3L);
    }
}

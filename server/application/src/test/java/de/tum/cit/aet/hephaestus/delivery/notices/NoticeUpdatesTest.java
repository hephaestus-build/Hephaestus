package de.tum.cit.aet.hephaestus.delivery.notices;

import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import de.tum.cit.aet.hephaestus.testconfig.BaseUnitTest;
import de.tum.cit.aet.hephaestus.workspaces.spi.ActiveWorkspaceIds;
import java.util.List;
import org.junit.jupiter.api.Test;

class NoticeUpdatesTest extends BaseUnitTest {
    @Test
    void shouldFinishOtherWorkspacesAndFailThePublicationForRetry() {
        var notices = mock(ConnectionNotices.class);
        var workspaces = mock(ActiveWorkspaceIds.class);
        var updates = new NoticeUpdates(notices, workspaces, mock());
        when(workspaces.activeTeamWorkspaceIds()).thenReturn(List.of(1L, 2L));
        doThrow(new IllegalStateException("Unavailable")).when(notices).refresh(1L);

        assertThatThrownBy(() -> updates.reconcile(new NoticeUpdates.CheckDue()))
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("1");
        verify(notices).refresh(2L);
    }
}

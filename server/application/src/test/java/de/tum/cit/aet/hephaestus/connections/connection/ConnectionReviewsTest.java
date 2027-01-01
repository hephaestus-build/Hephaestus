package de.tum.cit.aet.hephaestus.connections.connection;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.any;
import static org.mockito.Mockito.doReturn;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.spy;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import de.tum.cit.aet.hephaestus.accounts.auditlog.AuditLog;
import de.tum.cit.aet.hephaestus.connections.integrations.Integration.Operation;
import de.tum.cit.aet.hephaestus.platform.errors.AccessForbiddenException;
import de.tum.cit.aet.hephaestus.platform.errors.EntityNotFoundException;
import de.tum.cit.aet.hephaestus.workspaces.contract.MemberLocks;
import de.tum.cit.aet.hephaestus.workspaces.spi.WorkspaceLocks;
import java.util.Optional;
import java.util.Set;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

@Tag("unit")
class ConnectionReviewsTest {
    private final ConnectionRepository rows = mock();
    private final WorkspaceLocks workspaces = mock();
    private final MemberLocks members = mock();
    private final AuditLog audit = mock();
    private final ConnectionReviews reviews = new ConnectionReviews(workspaces, members, rows, audit);
    private final Connection connection = spy(new Connection());

    ConnectionReviewsTest() {
        doReturn(ConnectionState.ACTIVE).when(connection).getState();
        when(workspaces.holdActive(1)).thenReturn(true);
        when(rows.lockForSettings(1, 2)).thenReturn(Optional.of(connection));
        when(rows.findByIdAndWorkspaceId(2L, 1)).thenReturn(Optional.of(connection));
    }

    @Test
    void enablesTheFourWritesTogetherAndPreservesUnrelatedChoices() {
        connection.allowActions(Set.of(Operation.DIRECT_MESSAGE));
        when(members.holdAdmin(1, 3)).thenReturn(true);
        assertThat(reviews.enabled(1, 2)).isFalse();
        reviews.choose(1, 2, 3, true);
        assertThat(reviews.enabled(1, 2)).isTrue();
        assertThat(connection.getAllowedActions())
                .containsExactlyInAnyOrder(
                        Operation.COMMENT, Operation.REPLY, Operation.REACT, Operation.EDIT, Operation.DIRECT_MESSAGE);
        reviews.choose(1, 2, 3, true);
        reviews.choose(1, 2, 3, false);
        assertThat(connection.getAllowedActions()).containsExactly(Operation.DIRECT_MESSAGE);
        verify(audit, times(2)).record(any(de.tum.cit.aet.hephaestus.accounts.audit.spi.ConfigAuditEntry.class));
    }

    @Test
    void losingTheRoleOrCrossingWorkspacesChangesNothing() {
        assertThatThrownBy(() -> reviews.choose(1, 2, 3, true)).isInstanceOf(AccessForbiddenException.class);
        assertThatThrownBy(() -> reviews.choose(2, 2, 3, true)).isInstanceOf(EntityNotFoundException.class);
        assertThatThrownBy(() -> reviews.enabled(2, 2)).isInstanceOf(EntityNotFoundException.class);
        assertThat(connection.getAllowedActions()).isEmpty();
        verifyNoInteractions(audit);
    }
}

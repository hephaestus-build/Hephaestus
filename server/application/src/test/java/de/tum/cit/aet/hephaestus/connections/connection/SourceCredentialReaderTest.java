package de.tum.cit.aet.hephaestus.connections.connection;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatIllegalStateException;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import de.tum.cit.aet.hephaestus.testconfig.BaseUnitTest;
import de.tum.cit.aet.hephaestus.workspaces.WorkspaceSummaryFixtures;
import de.tum.cit.aet.hephaestus.workspaces.spi.WorkspaceSummaryQuery;
import de.tum.cit.aet.hephaestus.workspaces.spi.WorkspaceSummaryQuery.WorkspaceState;
import java.util.List;
import java.util.Optional;
import org.junit.jupiter.api.Test;

class SourceCredentialReaderTest extends BaseUnitTest {
    private final CredentialReader credentials = mock(CredentialReader.class);
    private final ConnectionRepository repository = mock(ConnectionRepository.class);
    private final WorkspaceSummaryQuery workspaces = WorkspaceSummaryFixtures.active(17L);
    private final SourceCredentialReader reader = new SourceCredentialReader(repository, credentials, workspaces);

    @Test
    void shouldRefuseBothTokenReadsBeforeDecryptingWhenTwoConnectionsAreActive() {
        when(repository.findByWorkspaceIdAndStateAndKindIn(
                        17L, ConnectionState.ACTIVE, SourceConnectionReader.SOURCE_KINDS))
                .thenReturn(List.of(mock(Connection.class), mock(Connection.class)));

        assertThatIllegalStateException().isThrownBy(() -> reader.withToken(17L));
        assertThatIllegalStateException().isThrownBy(() -> reader.withReadOnlyToken(17L));
        verifyNoInteractions(credentials);
    }

    @Test
    void shouldGiveNoCredentialForAnActiveConnectionOfAWorkspaceThatIsNotActive() {
        when(repository.findByWorkspaceIdAndStateAndKindIn(
                        17L, ConnectionState.ACTIVE, SourceConnectionReader.SOURCE_KINDS))
                .thenReturn(List.of(mock(Connection.class)));
        when(workspaces.findState(17L)).thenReturn(Optional.of(new WorkspaceState(17L, "acme", "SUSPENDED", false)));

        assertThat(reader.withToken(17L)).isEmpty();
        assertThat(reader.withReadOnlyToken(17L)).isEmpty();
        verifyNoInteractions(credentials);
    }
}

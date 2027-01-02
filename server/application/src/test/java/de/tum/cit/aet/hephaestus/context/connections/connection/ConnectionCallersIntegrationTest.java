package de.tum.cit.aet.hephaestus.context.connections.connection;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;

import de.tum.cit.aet.hephaestus.accounts.identities.spi.IntegrationKind;
import de.tum.cit.aet.hephaestus.organizations.workspaces.AbstractWorkspaceIntegrationTest;
import de.tum.cit.aet.hephaestus.organizations.workspaces.AccountType;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;

/** A test stands in for the caller of a repository. The application never does. */
class ConnectionCallersIntegrationTest extends AbstractWorkspaceIntegrationTest {
    @Autowired
    private ConnectionRepository connections;

    @Test
    void onlyACallFromATestOpensTheWorkspaceThatItNames() {
        long first = connect("first");
        long second = connect("second");

        assertThat(connections.findAll())
                .extracting(Connection::getWorkspaceId)
                .containsExactlyInAnyOrder(first, second);
        var application = new StoredConnectionQuery(connections, mock(), mock());
        assertThatThrownBy(() -> application.findAll(first, IntegrationKind.GITHUB))
                .hasStackTraceContaining("no workspace is bound");
    }

    private long connect(String slug) {
        var owner = persistUser("owner-" + slug);
        var workspace = createWorkspace(slug, slug, slug, AccountType.ORG, owner);
        connectActivitySource(workspace, ensureGitHubProvider());
        return workspace.getId();
    }
}

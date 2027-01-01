package de.tum.cit.aet.hephaestus.context.integrations.github.connections.connection;

import de.tum.cit.aet.hephaestus.accounts.identities.spi.IntegrationKind;
import de.tum.cit.aet.hephaestus.context.connections.connection.ConnectionSettings;
import de.tum.cit.aet.hephaestus.context.connections.connection.StoredConnectionQuery;
import de.tum.cit.aet.hephaestus.context.connections.integrations.ConnectionConfig;
import de.tum.cit.aet.hephaestus.context.connections.integrations.WorkspaceConnectionRef;
import de.tum.cit.aet.hephaestus.context.integrations.github.connections.GitHubTokenAccounts;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

@Component
@RequiredArgsConstructor
class StoredGitHubTokenAccounts implements GitHubTokenAccounts {
    private final StoredConnectionQuery connections;
    private final ConnectionSettings settings;

    @Override
    @Transactional
    public void recordAccount(long workspaceId, long connectionId, long accountId, String login) {
        var ref = new WorkspaceConnectionRef(IntegrationKind.GITHUB, workspaceId, null, connectionId);
        if (connections
                .findActive(ref)
                .filter(active -> lacksAccount(active.config()))
                .isEmpty()) return;
        settings.recordTokenOrganization(
                ref,
                accountId,
                login,
                current -> current instanceof GitHubPatConfig token && lacksAccount(token)
                        ? new GitHubPatConfig(token.serverUrl(), accountId)
                        : current);
    }

    private static boolean lacksAccount(ConnectionConfig config) {
        return config instanceof GitHubPatConfig token && token.accountId() == null;
    }
}

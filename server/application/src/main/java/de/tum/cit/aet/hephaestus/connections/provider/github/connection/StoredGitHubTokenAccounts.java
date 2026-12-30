package de.tum.cit.aet.hephaestus.connections.provider.github.connection;

import de.tum.cit.aet.hephaestus.accounts.identity.spi.IntegrationKind;
import de.tum.cit.aet.hephaestus.connections.connection.ConnectionSettings;
import de.tum.cit.aet.hephaestus.connections.connection.StoredConnectionQuery;
import de.tum.cit.aet.hephaestus.connections.provider.ConnectionConfig;
import de.tum.cit.aet.hephaestus.connections.provider.github.GitHubTokenAccounts;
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
    public void recordAccount(long workspaceId, long accountId, String login) {
        if (connections
                .findActive(workspaceId, IntegrationKind.GITHUB)
                .filter(active -> lacksAccount(active.config()))
                .isEmpty()) return;
        settings.recordTokenOrganization(
                workspaceId,
                IntegrationKind.GITHUB,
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

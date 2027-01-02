package de.tum.cit.aet.hephaestus.context.connections.connection;

import de.tum.cit.aet.hephaestus.context.connections.connection.ConnectionLifecycle.Cause;
import de.tum.cit.aet.hephaestus.context.connections.integrations.ConnectionConfig;
import de.tum.cit.aet.hephaestus.context.connections.integrations.ConnectionTarget;
import de.tum.cit.aet.hephaestus.context.connections.integrations.CredentialBundle.BearerToken;
import de.tum.cit.aet.hephaestus.organizations.workspaces.AccountType;
import de.tum.cit.aet.hephaestus.organizations.workspaces.WorkspaceRepository;
import de.tum.cit.aet.hephaestus.organizations.workspaces.spi.WorkspaceRoots;
import de.tum.cit.aet.hephaestus.testconfig.WorkFixtures;
import java.util.Objects;
import org.springframework.beans.factory.BeanFactory;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * Workspaces that started with a token. No request makes one any more, but installations still have them: the first
 * connection names the members of the workspace, and a GitHub token can have no stored account.
 */
public final class TokenConnections {
    private TokenConnections() {}

    /** Stores the first connection of the workspace, in the caller's transaction if there is one. */
    public static long connect(
            BeanFactory beans, long workspaceId, ConnectionConfig config, String account, String token) {
        var connections = beans.getBean(ConnectionRepository.class);
        var roots = beans.getBean(WorkspaceRoots.class);
        var cause = new Cause("PAT_PROVISIONED", "SYSTEM", "test", "test-" + workspaceId, "Provisioned by a test");
        var credential = new BearerToken(token, null);
        var transactions = new TransactionTemplate(beans.getBean(PlatformTransactionManager.class));
        return WorkFixtures.inWorkspace(
                workspaceId,
                () -> Objects.requireNonNull(transactions.execute(status -> {
                    beans.getBean(SourceProviderNamespaces.class).holdBeforeConnection();
                    beans.getBean(ProviderResourceAdoption.class)
                            .requireAdoptable(
                                    new ConnectionTarget(config.kind(), workspaceId, null), config, credential);
                    var fresh = new Connection(workspaceId, config.kind(), config);
                    fresh.setDisplayName(account);
                    roots.beginConnection(workspaceId);
                    AccountType type = beans.getBean(WorkspaceRepository.class)
                            .findById(workspaceId)
                            .orElseThrow()
                            .getAccountType();
                    String accountId = config.tokenAccountId();
                    if (accountId != null && type != null) {
                        fresh.confirmRoot(new Connection.Root(Long.parseLong(accountId), type, account, null));
                    }
                    Connection connection =
                            beans.getBean(ConnectionLifecycle.class).connectNew(connections.save(fresh), cause);
                    beans.getBean(StoreCredential.class).store(connection, credential, cause);
                    long id = Objects.requireNonNull(connection.getId());
                    if (type == AccountType.ORG) roots.designateRoster(workspaceId, id);
                    return id;
                })));
    }
}

package de.tum.cit.aet.hephaestus.context.connections.connection;

import de.tum.cit.aet.hephaestus.context.connections.contract.ConnectedRepositories;
import de.tum.cit.aet.hephaestus.context.connections.contract.InstalledAccount;
import de.tum.cit.aet.hephaestus.context.connections.integrations.ConnectFailure;
import de.tum.cit.aet.hephaestus.context.connections.integrations.ConnectRefusedException;
import de.tum.cit.aet.hephaestus.context.connections.integrations.ConnectionConfig;
import de.tum.cit.aet.hephaestus.organizations.workspaces.spi.WorkspaceProviderAccounts;
import de.tum.cit.aet.hephaestus.platform.privacy.spi.OwnerScope;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import de.tum.cit.aet.hephaestus.platform.tenancy.OrganizationJobs;
import java.util.List;
import java.util.Objects;
import java.util.function.Supplier;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

/** Store the verified account on the connection before its first sync. */
@Service
@OwnerScope.StoredOwnerOperation
@ConditionalOnServerRole
@RequiredArgsConstructor
@Transactional(propagation = Propagation.MANDATORY)
public class InstalledAccounts {
    private final OwnerScope scope;
    private final ConnectionProvisioning provisioning;
    private final ConnectedRepositories repositories;
    private final WorkspaceProviderAccounts accounts;
    private final ConnectionRepository connections;

    public <T> T connectByPerson(
            long installationId,
            ConnectionConfig config,
            InstalledAccount account,
            long workspaceId,
            Supplier<T> connection) {
        requireSameAccount(workspaceId, config, account);
        T stored = connection.get();
        OrganizationJobs.workspace(workspaceId).run(() -> {
            scope.keepWorkspaceJob(workspaceId);
            provisioning.recordInstallationRoot(workspaceId, config, account);
            repositories.follow(installationId, account, workspaceId, false, List.of());
        });
        return stored;
    }

    /** A login can change owners. Only a verified ID on this server can identify an earlier account. */
    private void requireSameAccount(long workspaceId, ConnectionConfig config, InstalledAccount account) {
        var earlier = connections.findByWorkspaceIdAndKind(workspaceId, config.kind()).stream()
                .filter(row -> row.getConfig().sourceOrigin(config.kind()).equals(config.sourceOrigin(config.kind())))
                .toList();
        if (earlier.isEmpty()) return;
        String id = Long.toString(Objects.requireNonNull(account.id()));
        boolean additional = false;
        for (var row : earlier) {
            var root = row.getRoot();
            var known = root == null ? row.getConfig().tokenAccountId() : Long.toString(root.nativeId());
            if (Objects.equals(config.providerAccountId(), row.getConfig().providerAccountId())) {
                if (known == null || id.equals(known)) return;
                additional = false;
                break;
            }
            if (id.equals(known) || (row.getState() == ConnectionState.ACTIVE && known != null)) additional = true;
        }
        if (additional) return;
        String expected = accounts.providerAccount(workspaceId).orElseThrow().accountLogin();
        throw new ConnectRefusedException(
                ConnectFailure.OTHER_ACCOUNT,
                "This workspace was connected to the GitHub account " + expected + " before. The app is installed on "
                        + account.login()
                        + ", and Hephaestus cannot confirm that this is the same account. Install the app on the"
                        + " account from before.");
    }
}

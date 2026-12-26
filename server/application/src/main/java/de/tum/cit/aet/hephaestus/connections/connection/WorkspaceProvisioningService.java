package de.tum.cit.aet.hephaestus.connections.connection;

import de.tum.cit.aet.hephaestus.accounts.identity.spi.IdentityProviderLookup;
import de.tum.cit.aet.hephaestus.accounts.identity.spi.IntegrationKind;
import de.tum.cit.aet.hephaestus.accounts.privacy.spi.PersonDataCopyFence;
import de.tum.cit.aet.hephaestus.connections.provider.BootstrapOwner;
import de.tum.cit.aet.hephaestus.connections.provider.SelectedRepository;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import de.tum.cit.aet.hephaestus.workspaces.spi.NewWorkspaces;
import de.tum.cit.aet.hephaestus.workspaces.spi.WorkspaceLookup;
import de.tum.cit.aet.hephaestus.workspaces.spi.WorkspaceRepositoryExclusion;
import de.tum.cit.aet.hephaestus.workspaces.spi.WorkspaceRepositoryExclusion.ExcludedRepository;
import java.util.List;
import java.util.Objects;
import java.util.function.LongSupplier;
import org.jspecify.annotations.Nullable;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import org.springframework.transaction.support.TransactionTemplate;

@Service
@ConditionalOnServerRole
public class WorkspaceProvisioningService {

    private static final Logger log = LoggerFactory.getLogger(WorkspaceProvisioningService.class);

    private final NewWorkspaces workspaces;
    private final WorkspaceLookup lookup;
    private final ConnectedRepositories followed;
    private final BootstrapPeople people;
    private final IdentityProviderLookup providers;
    private final IdentityProviderLookup.Registration namespaces;
    private final PersonDataCopyFence copies;
    private final WorkspaceTokens tokens;
    private final ActiveConnections sources;
    private final TransactionTemplate writes;
    private final List<WorkspaceRepositoryExclusion> exclusions;

    WorkspaceProvisioningService(
            NewWorkspaces workspaces,
            WorkspaceLookup lookup,
            ConnectedRepositories followed,
            BootstrapPeople people,
            IdentityProviderLookup providers,
            IdentityProviderLookup.Registration namespaces,
            PersonDataCopyFence copies,
            WorkspaceTokens tokens,
            ActiveConnections sources,
            PlatformTransactionManager transactions,
            List<WorkspaceRepositoryExclusion> exclusions) {
        this.writes = new TransactionTemplate(transactions);
        this.exclusions = List.copyOf(exclusions);
        this.workspaces = workspaces;
        this.lookup = lookup;
        this.followed = followed;
        this.people = people;
        this.providers = providers;
        this.namespaces = namespaces;
        this.copies = copies;
        this.tokens = tokens;
        this.sources = sources;
    }

    /** The first team workspace of this server. Its settings name each repository to follow. */
    public void startFirst(IntegrationKind kind, String accountLogin, String token, List<String> paths) {
        requireNoTransaction();
        if (lookup.anyExists()) {
            writes.executeWithoutResult(status -> addDefaultAdmin(accountLogin));
            return;
        }

        var source = new WorkspaceTokens.Request(kind, accountLogin, null, null, token, null);
        var confirmed = tokens.confirm(source);
        long providerId = providers
                .findId(kind.scmProviderType(), confirmed.serverUrl())
                .orElseThrow(
                        () -> new IllegalStateException("IdentityProvider for " + kind.displayName() + " not found"));
        LongSupplier owner = people.existing(providerId, accountLogin).orElseGet(() -> {
            var profile = tokens.findOwner(source);
            var user = new BootstrapOwner(
                    profile.nativeId(), profile.login(), profile.name(), profile.avatarUrl(), profile.htmlUrl(), false);
            return () -> people.store(
                    providerId,
                    user,
                    Objects.requireNonNullElse(user.login(), accountLogin),
                    Objects.requireNonNullElse(user.name(), accountLogin));
        });
        List<ExcludedRepository> excluded = exclusions.stream()
                .flatMap(exclusion -> exclusion.current().stream())
                .toList();
        List<SelectedRepository> repositories = paths.stream()
                .filter(Objects::nonNull)
                .map(String::trim)
                .filter(name -> !name.isBlank())
                .filter(name -> excluded.stream().noneMatch(repository -> repository.hasName(name)))
                .map(name -> tokens.findRepository(source, name)
                        .filter(found -> found.nativeId() > 0 && name.equalsIgnoreCase(found.nameWithOwner()))
                        .orElseThrow(() -> new IllegalStateException("We could not verify the " + kind.displayName()
                                + " repository ID. Check the repository name and token access.")))
                .filter(identity -> excluded.stream().noneMatch(repository -> repository.hasId(identity.nativeId())))
                .toList();
        writes.executeWithoutResult(status -> {
            // An erasure takes the copy fence before the owner's identity key and login lock.
            copies.holdForCapture();
            if (lookup.anyExists()) {
                addDefaultAdmin(accountLogin);
                return;
            }
            long id = workspaces.createDefault(
                    accountLogin,
                    kind.path() + "-pat-" + accountLogin,
                    accountLogin,
                    confirmed.accountType(),
                    owner.getAsLong());
            followed.followFirst(id, false, repositories);
            confirmed.attach(id);
            people.admin().ifPresent(admin -> workspaces.addAdmin(id, admin));
            log.info("Created default PAT workspace: workspaceId={}", id);
        });
    }

    private void addDefaultAdmin(String login) {
        people.admin().ifPresent(admin -> workspaces.addAdminToDefault(login, admin));
    }

    /** A workspace for one group, even on a server with other workspaces. It follows the whole group. */
    public void startGroup(IntegrationKind kind, String groupPath, String token, @Nullable String server) {
        requireNoTransaction();
        var existing = workspaces.matching(groupPath);
        if (!existing.isEmpty()) {
            if (existing.stream().noneMatch(id -> sources.findActive(id, kind).isPresent())) {
                log.warn(
                        "Skipped {} PAT workspace creation, matching workspace has no ACTIVE {}"
                                + " Connection: workspaceIds={}, groupPath={}",
                        kind.displayName(),
                        kind.displayName(),
                        existing,
                        groupPath);
            }
            return;
        }

        var source = new WorkspaceTokens.Request(kind, groupPath, null, server, token, null);
        var confirmed = tokens.confirm(source);
        String serverUrl = confirmed.serverUrl();
        LongSupplier owner = providers
                .findId(kind.scmProviderType(), serverUrl)
                .flatMap(provider -> people.existing(provider, groupPath))
                .orElseGet(() -> {
                    var user = tokens.findOwner(source);
                    String login = Objects.requireNonNullElse(user.login(), groupPath);
                    return () -> {
                        long provider = providers
                                .findId(kind.scmProviderType(), serverUrl)
                                .orElseGet(() -> {
                                    log.info("Creating the identity provider of a new server: serverUrl={}", serverUrl);
                                    return namespaces.createIdentityProvider(kind.scmProviderType(), serverUrl);
                                });
                        return people.store(provider, user, login, Objects.requireNonNullElse(user.name(), login));
                    };
                });
        writes.executeWithoutResult(status -> {
            copies.holdForCapture();
            if (!workspaces.matching(groupPath).isEmpty()) return;
            String name = groupPath.substring(groupPath.lastIndexOf('/') + 1);
            long id = workspaces.createDefault(
                    groupPath,
                    kind.path() + "-pat-" + serverUrl + "-" + groupPath,
                    name,
                    confirmed.accountType(),
                    owner.getAsLong());
            followed.followFirst(id, true, List.of());
            confirmed.attach(id);
            people.admin().ifPresent(admin -> workspaces.addAdmin(id, admin));
            log.info("Created default {} PAT workspace: workspaceId={}", kind.displayName(), id);
        });
    }

    private static void requireNoTransaction() {
        if (TransactionSynchronizationManager.isActualTransactionActive())
            throw new IllegalStateException("Workspace bootstrap cannot hold a transaction across provider reads");
    }
}

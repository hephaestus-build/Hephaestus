package de.tum.cit.aet.hephaestus.context.integrations.github.connections.connection;

import de.tum.cit.aet.hephaestus.accounts.identities.spi.IntegrationKind;
import de.tum.cit.aet.hephaestus.accounts.identities.spi.ProviderReference;
import de.tum.cit.aet.hephaestus.context.connections.contract.ConnectionPurpose;
import de.tum.cit.aet.hephaestus.context.connections.integrations.AuthMode;
import de.tum.cit.aet.hephaestus.context.connections.integrations.ConnectionConfig;
import de.tum.cit.aet.hephaestus.organizations.workspaces.AccountType;
import de.tum.cit.aet.hephaestus.platform.privacy.spi.PersonSourceNamespace;
import de.tum.cit.aet.hephaestus.platform.security.ServerAddress;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import org.jspecify.annotations.Nullable;

/**
 * @param accountId GitHub's ID of the organization or person that the workspace reads, which stays when the login changes.
 *     Null for a connection that no check has named an account for yet
 */
public record GitHubPatConfig(
        @Nullable String serverUrl, @Nullable Long accountId) implements ConnectionConfig {
    public GitHubPatConfig {
        serverUrl = new ServerAddress(Objects.requireNonNullElse(serverUrl, PersonSourceNamespace.GITHUB_DEFAULT_URL))
                .value();
    }

    public GitHubPatConfig(@Nullable String serverUrl) {
        this(serverUrl, null);
    }

    @Override
    public ProviderReference.Place rootPlace(
            ProviderReference.Origin origin, long nativeId, AccountType type, String path) {
        if (accountId == null || accountId != nativeId) return ProviderReference.UNAVAILABLE;
        return GitHubAppConfig.accountPlace(origin, nativeId, type, path);
    }

    @Override
    public IntegrationKind kind() {
        return IntegrationKind.GITHUB;
    }

    @Override
    public @Nullable String configuredUrl() {
        return serverUrl;
    }

    /** Not {@link #providerAccountId}: that one belongs to one workspace, and two can read an account with a token. */
    @Override
    public @Nullable String tokenAccountId() {
        return accountId == null ? null : accountId.toString();
    }

    /** The check names the account of a connection that stored none. */
    @Override
    public GitHubPatConfig reconnected(ConnectionConfig confirmed) {
        return new GitHubPatConfig(serverUrl, ((GitHubPatConfig) confirmed).accountId());
    }

    @Override
    public CredentialUse credentialUse() {
        return CredentialUse.PASTED;
    }

    /** Only the read that settles a write which already left. */
    @Override
    public Set<ConnectionPurpose> purposesWhileInactive() {
        return Set.of(ConnectionPurpose.STARTED_WRITE);
    }

    @Override
    public Optional<SourceAccess> sourceAccess() {
        return Optional.of(new SourceAccess(AuthMode.ACCESS_TOKEN, Objects.requireNonNull(serverUrl), null));
    }
}

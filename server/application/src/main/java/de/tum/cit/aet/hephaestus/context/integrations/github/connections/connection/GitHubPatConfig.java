package de.tum.cit.aet.hephaestus.context.integrations.github.connections.connection;

import com.fasterxml.jackson.annotation.JsonProperty;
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
        @JsonProperty("serverUrl") @Nullable ServerAddress server,
        @Nullable Long accountId) implements ConnectionConfig {
    public GitHubPatConfig {
        if (server == null) server = ServerAddress.of(PersonSourceNamespace.GITHUB_DEFAULT_URL);
    }

    public GitHubPatConfig(@Nullable String serverUrl) {
        this(serverUrl == null ? null : ServerAddress.of(serverUrl), null);
    }

    public String serverUrl() {
        return Objects.requireNonNull(server).value();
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

    /** Not {@link #providerAccountId}: that one belongs to one workspace, and two can read an account with a token. */
    @Override
    public @Nullable String tokenAccountId() {
        return accountId == null ? null : accountId.toString();
    }

    /** The check names the account of a connection that stored none. */
    @Override
    public GitHubPatConfig reconnected(ConnectionConfig confirmed) {
        return new GitHubPatConfig(server, ((GitHubPatConfig) confirmed).accountId());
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
        return Optional.of(new SourceAccess(AuthMode.ACCESS_TOKEN, Objects.requireNonNull(server), null));
    }
}

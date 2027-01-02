package de.tum.cit.aet.hephaestus.context.integrations.github.connections.connection;

import com.fasterxml.jackson.annotation.JsonProperty;
import de.tum.cit.aet.hephaestus.accounts.identities.spi.IntegrationKind;
import de.tum.cit.aet.hephaestus.accounts.identities.spi.ProviderReference;
import de.tum.cit.aet.hephaestus.context.connections.contract.ConnectionPurpose;
import de.tum.cit.aet.hephaestus.context.connections.integrations.AuthMode;
import de.tum.cit.aet.hephaestus.context.connections.integrations.ConnectionConfig;
import de.tum.cit.aet.hephaestus.organizations.workspaces.AccountType;
import de.tum.cit.aet.hephaestus.platform.privacy.spi.PersonSourceNamespace;
import de.tum.cit.aet.hephaestus.platform.security.ScmOrigin;
import de.tum.cit.aet.hephaestus.platform.security.ServerAddress;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import org.jspecify.annotations.Nullable;

public record GitHubAppConfig(
        @Nullable Long installationId,
        @Nullable Long appId,
        @JsonProperty("serverUrl") @Nullable ServerAddress server) implements ConnectionConfig {
    public GitHubAppConfig(@Nullable Long installationId, @Nullable String serverUrl) {
        this(installationId, null, serverUrl == null ? null : ServerAddress.of(serverUrl));
    }

    public String serverUrl() {
        return Objects.requireNonNull(server).value();
    }

    @Override
    public ProviderReference.Place rootPlace(
            ProviderReference.Origin origin, long nativeId, AccountType type, String path) {
        return accountPlace(origin, nativeId, type, path);
    }

    static ProviderReference.Place accountPlace(
            ProviderReference.Origin origin, long nativeId, AccountType type, String path) {
        if (nativeId <= 0 || !path.matches("[A-Za-z0-9][A-Za-z0-9-]*")) return ProviderReference.UNAVAILABLE;
        boolean organization = type == AccountType.ORG;
        return new ProviderReference.VisiblePlace(
                "AVAILABLE",
                Long.toString(nativeId),
                organization ? "scm.organization" : "scm.account",
                origin,
                organization
                        ? new ProviderReference.Noun("organization", "organizations")
                        : new ProviderReference.Noun("account", "accounts"),
                null,
                path,
                path,
                null,
                null,
                null,
                null);
    }

    /** The URL must be the one GitHub returned for this installation on the verified account. */
    @Override
    public @Nullable String managementUrl(AccountType type, String path, @Nullable String reported) {
        if (reported == null
                || installationId == null
                || installationId <= 0
                || !path.matches("[A-Za-z0-9][A-Za-z0-9-]*")) return null;
        var origin = ScmOrigin.serverUrl(serverUrl())
                .filter(url -> url.startsWith("https://"))
                .orElse(null);
        if (origin == null) return null;
        var account = type == AccountType.ORG ? "/organizations/" + path : "";
        return reported.equals(origin + account + "/settings/installations/" + installationId) ? reported : null;
    }

    @Override
    public IntegrationKind kind() {
        return IntegrationKind.GITHUB;
    }

    @Override
    public @Nullable String providerAccountId() {
        return installationId == null ? null : installationId.toString();
    }

    /** The App has no token, and its installation is not the account. */
    @Override
    public @Nullable String tokenAccountId() {
        return null;
    }

    /** The App signs in with its own key. */
    @Override
    public CredentialUse credentialUse() {
        return CredentialUse.IDENTITY;
    }

    /** Only the read that settles a write which already left. */
    @Override
    public Set<ConnectionPurpose> purposesWhileInactive() {
        return Set.of(ConnectionPurpose.STARTED_WRITE);
    }

    @Override
    public boolean usesInstallation(long app, String installation) {
        return app > 0
                && Objects.equals(appId, app)
                && installationId != null
                && installationId.toString().equals(installation);
    }

    @Override
    public Optional<SourceAccess> sourceAccess() {
        return Optional.of(new SourceAccess(AuthMode.INSTALLATION_APP, Objects.requireNonNull(server), installationId));
    }

    public GitHubAppConfig {
        if (server == null) server = ServerAddress.of(PersonSourceNamespace.GITHUB_DEFAULT_URL);
    }
}

package de.tum.cit.aet.hephaestus.connections.provider.github.connection;

import de.tum.cit.aet.hephaestus.accounts.identity.spi.IntegrationKind;
import de.tum.cit.aet.hephaestus.accounts.identity.spi.ProviderReference;
import de.tum.cit.aet.hephaestus.accounts.privacy.spi.PersonSourceNamespace;
import de.tum.cit.aet.hephaestus.connections.contract.ConnectionPurpose;
import de.tum.cit.aet.hephaestus.connections.provider.AuthMode;
import de.tum.cit.aet.hephaestus.connections.provider.ConnectionConfig;
import de.tum.cit.aet.hephaestus.platform.security.ScmOrigin;
import de.tum.cit.aet.hephaestus.workspaces.AccountType;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import org.jspecify.annotations.Nullable;

public record GitHubAppConfig(
        @Nullable Long installationId,
        @Nullable Long appId,
        @Nullable String serverUrl) implements ConnectionConfig {
    public GitHubAppConfig(@Nullable Long installationId, @Nullable String serverUrl) {
        this(installationId, null, serverUrl);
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

    @Override
    public @Nullable String managementUrl(AccountType type, String path, @Nullable String reported) {
        if (reported == null
                || installationId == null
                || installationId <= 0
                || !path.matches("[A-Za-z0-9][A-Za-z0-9-]*")) return null;
        var origin = ScmOrigin.serverUrl(serverUrl)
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

    @Override
    public @Nullable String configuredUrl() {
        return serverUrl;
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
    public Optional<SourceAccess> sourceAccess() {
        return Optional.of(
                new SourceAccess(AuthMode.INSTALLATION_APP, Objects.requireNonNull(serverUrl), installationId));
    }

    /** The URL must be the one GitHub returned for this installation on the verified account. */
    public @Nullable String managementUrl(AccountType type, String path, @Nullable String reported) {
        if (reported == null
                || installationId == null
                || installationId <= 0
                || !path.matches("[A-Za-z0-9][A-Za-z0-9-]*")) return null;
        String origin = ScmOrigin.serverUrl(serverUrl)
                .filter(url -> url.startsWith("https://"))
                .orElse(null);
        if (origin == null) return null;
        String account = type == AccountType.ORG ? "/organizations/" + path : "";
        return reported.equals(origin + account + "/settings/installations/" + installationId) ? reported : null;
    }

    public GitHubAppConfig {
        serverUrl = Objects.requireNonNullElse(serverUrl, PersonSourceNamespace.GITHUB_DEFAULT_URL);
    }
}

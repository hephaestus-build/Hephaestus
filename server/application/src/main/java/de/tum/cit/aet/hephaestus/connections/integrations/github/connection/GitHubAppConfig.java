package de.tum.cit.aet.hephaestus.connections.integrations.github.connection;

import de.tum.cit.aet.hephaestus.accounts.identity.spi.IntegrationKind;
import de.tum.cit.aet.hephaestus.accounts.identity.spi.ProviderReference;
import de.tum.cit.aet.hephaestus.accounts.privacy.spi.PersonSourceNamespace;
import de.tum.cit.aet.hephaestus.connections.connection.StoredConnectionQuery;
import de.tum.cit.aet.hephaestus.connections.contract.ConnectionPurpose;
import de.tum.cit.aet.hephaestus.connections.integrations.AuthMode;
import de.tum.cit.aet.hephaestus.connections.integrations.ConnectionConfig;
import de.tum.cit.aet.hephaestus.platform.provider.SourceControlContract;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import de.tum.cit.aet.hephaestus.platform.security.ScmOrigin;
import de.tum.cit.aet.hephaestus.workspaces.AccountType;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import org.jspecify.annotations.Nullable;
import org.springframework.modulith.NamedInterface;
import org.springframework.stereotype.Component;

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

    /** The URL must be the one GitHub returned for this installation on the verified account. */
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

    public GitHubAppConfig {
        serverUrl = Objects.requireNonNullElse(serverUrl, PersonSourceNamespace.GITHUB_DEFAULT_URL);
    }

    /** Reads the installations of a closed workspace, including connections that have ended. */
    @Component
    @ConditionalOnServerRole
    @SourceControlContract
    @NamedInterface(name = "github", propagate = false)
    public static class InstallationHistory {
        private final StoredConnectionQuery connections;

        InstallationHistory(StoredConnectionQuery connections) {
            this.connections = connections;
        }

        /** Empty if even one installation cannot be verified with the configured App on github.com. */
        public Optional<List<Long>> ofApp(long workspaceId, long appId) {
            List<Long> ids = new ArrayList<>();
            for (var row : connections.findAll(workspaceId, IntegrationKind.GITHUB)) {
                if (!(row.config() instanceof GitHubAppConfig installation)) continue;
                Long id = installation.installationId();
                if (id == null
                        || id <= 0
                        || appId <= 0
                        || !Objects.equals(installation.appId(), appId)
                        || !ScmOrigin.same(installation.serverUrl(), PersonSourceNamespace.GITHUB_DEFAULT_URL)) {
                    return Optional.empty();
                }
                ids.add(id);
            }
            return Optional.of(List.copyOf(ids));
        }
    }
}

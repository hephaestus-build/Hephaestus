package de.tum.cit.aet.hephaestus.connections.provider.github.connection;

import de.tum.cit.aet.hephaestus.accounts.identity.spi.IntegrationKind;
import de.tum.cit.aet.hephaestus.accounts.privacy.spi.PersonSourceNamespace;
import de.tum.cit.aet.hephaestus.connections.provider.AuthMode;
import de.tum.cit.aet.hephaestus.connections.provider.ConnectionConfig;
import java.util.Objects;
import java.util.Optional;
import org.jspecify.annotations.Nullable;

public record GitHubAppConfig(
        @Nullable Long installationId,
        @Nullable Long appId,
        @Nullable String serverUrl) implements ConnectionConfig {
    public GitHubAppConfig(@Nullable Long installationId, @Nullable String serverUrl) {
        this(installationId, null, serverUrl);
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

    @Override
    public Optional<SourceAccess> sourceAccess() {
        return Optional.of(
                new SourceAccess(AuthMode.INSTALLATION_APP, Objects.requireNonNull(serverUrl), installationId));
    }

    public GitHubAppConfig {
        serverUrl = Objects.requireNonNullElse(serverUrl, PersonSourceNamespace.GITHUB_DEFAULT_URL);
    }
}

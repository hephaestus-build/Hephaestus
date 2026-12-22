package de.tum.cit.aet.hephaestus.connections.scm.github.connect;

import de.tum.cit.aet.hephaestus.accounts.identity.spi.IntegrationKind;
import de.tum.cit.aet.hephaestus.accounts.privacy.spi.PersonSourceNamespace;
import de.tum.cit.aet.hephaestus.connections.api.AuthMode;
import de.tum.cit.aet.hephaestus.connections.connection.ConnectionConfig;
import de.tum.cit.aet.hephaestus.connections.connection.ConnectionConfig.CredentialUse;
import java.util.Objects;
import java.util.Optional;
import org.jspecify.annotations.Nullable;
import org.springframework.modulith.NamedInterface;

@NamedInterface(name = "api", propagate = false)
public record GitHubAppConfig(
        @Nullable Long installationId,
        @Nullable Long appId,
        @Nullable String orgLogin,
        @Nullable String serverUrl) implements ConnectionConfig {
    public GitHubAppConfig(@Nullable Long installationId, @Nullable String orgLogin, @Nullable String serverUrl) {
        this(installationId, null, orgLogin, serverUrl);
    }

    @Override
    public IntegrationKind kind() {
        return IntegrationKind.GITHUB;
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

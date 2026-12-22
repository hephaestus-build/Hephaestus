package de.tum.cit.aet.hephaestus.connections.provider.github.connection;

import de.tum.cit.aet.hephaestus.accounts.identity.spi.IntegrationKind;
import de.tum.cit.aet.hephaestus.accounts.privacy.spi.PersonSourceNamespace;
import de.tum.cit.aet.hephaestus.connections.provider.AuthMode;
import de.tum.cit.aet.hephaestus.connections.provider.ConnectionConfig;
import java.util.Objects;
import java.util.Optional;
import org.jspecify.annotations.Nullable;

public record GitHubPatConfig(@Nullable String serverUrl) implements ConnectionConfig {
    public GitHubPatConfig {
        serverUrl = Objects.requireNonNullElse(serverUrl, PersonSourceNamespace.GITHUB_DEFAULT_URL);
    }

    @Override
    public IntegrationKind kind() {
        return IntegrationKind.GITHUB;
    }

    @Override
    public @Nullable String configuredUrl() {
        return serverUrl;
    }

    @Override
    public CredentialUse credentialUse() {
        return CredentialUse.PASTED;
    }

    @Override
    public Optional<SourceAccess> sourceAccess() {
        return Optional.of(new SourceAccess(AuthMode.ACCESS_TOKEN, Objects.requireNonNull(serverUrl), null));
    }
}

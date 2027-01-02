package de.tum.cit.aet.hephaestus.context.integrations.github.connections.connection;

import de.tum.cit.aet.hephaestus.accounts.identities.spi.IntegrationKind;
import de.tum.cit.aet.hephaestus.context.connections.integrations.ConnectionConfig;
import de.tum.cit.aet.hephaestus.context.connections.integrations.CredentialBundle;
import de.tum.cit.aet.hephaestus.context.connections.integrations.HeldResources;
import de.tum.cit.aet.hephaestus.context.connections.integrations.ProviderResource;
import java.util.List;
import java.util.Optional;
import java.util.function.Supplier;
import org.jspecify.annotations.Nullable;
import org.springframework.stereotype.Component;

/** The GitHub account owns the app installation. A workspace disconnect removes no resource at GitHub. */
@Component
public class GitHubHeldResources implements HeldResources {
    @Override
    public IntegrationKind kind() {
        return IntegrationKind.GITHUB;
    }

    @Override
    public List<ProviderResource> of(ConnectionConfig config, @Nullable CredentialBundle credential) {
        return List.of();
    }

    @Override
    public List<ProviderResource> lessExact(ProviderResource resource) {
        return List.of();
    }

    @Override
    public boolean overlaps(ProviderResource owned, ProviderResource target) {
        return false;
    }

    @Override
    public Optional<CredentialBundle> removalCredential(
            ProviderResource target, ConnectionConfig config, Supplier<Optional<CredentialBundle>> stored) {
        return Optional.empty();
    }
}

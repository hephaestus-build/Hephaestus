package de.tum.cit.aet.hephaestus.connections.figma;

import de.tum.cit.aet.hephaestus.accounts.identity.spi.IntegrationKind;
import de.tum.cit.aet.hephaestus.connections.api.ApiCredentialProvider.CredentialBundle;
import de.tum.cit.aet.hephaestus.connections.connection.ConnectionConfig;
import de.tum.cit.aet.hephaestus.connections.provider.ProviderResourceAdapter.Resource;
import de.tum.cit.aet.hephaestus.connections.repair.HeldResources;
import java.util.List;
import java.util.Optional;
import java.util.function.Supplier;
import org.jspecify.annotations.Nullable;
import org.springframework.stereotype.Component;

/** Hephaestus only reads Figma files. It creates nothing there. */
@Component
public class FigmaHeldResources implements HeldResources {

    @Override
    public IntegrationKind kind() {
        return IntegrationKind.FIGMA;
    }

    @Override
    public List<Resource> of(
            @Nullable String instanceKey, ConnectionConfig config, @Nullable CredentialBundle credential) {
        return List.of();
    }

    @Override
    public List<Resource> lessExact(Resource resource) {
        return List.of();
    }

    @Override
    public boolean overlaps(Resource owned, Resource target) {
        return false;
    }

    @Override
    public Optional<CredentialBundle> removalCredential(
            Resource target, ConnectionConfig config, Supplier<Optional<CredentialBundle>> stored) {
        return Optional.empty();
    }
}

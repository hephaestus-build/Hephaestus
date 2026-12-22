package de.tum.cit.aet.hephaestus.connections.outline;

import de.tum.cit.aet.hephaestus.accounts.identity.spi.IntegrationKind;
import de.tum.cit.aet.hephaestus.connections.api.ApiCredentialProvider.CredentialBundle;
import de.tum.cit.aet.hephaestus.connections.connection.ConnectionConfig;
import de.tum.cit.aet.hephaestus.connections.connection.ConnectionConfig.OutlineConfig;
import de.tum.cit.aet.hephaestus.connections.provider.ProviderResourceAdapter;
import de.tum.cit.aet.hephaestus.connections.provider.ProviderResourceAdapter.Resource;
import de.tum.cit.aet.hephaestus.connections.provider.ProviderResourceAdapter.ResourceType;
import de.tum.cit.aet.hephaestus.connections.repair.HeldResources;
import de.tum.cit.aet.hephaestus.platform.security.ScmOrigin;
import de.tum.cit.aet.hephaestus.platform.web.PublicApiUrls;
import java.util.List;
import java.util.Optional;
import java.util.function.Supplier;
import lombok.RequiredArgsConstructor;
import org.jspecify.annotations.Nullable;
import org.springframework.stereotype.Component;

/** The webhook subscription of a connection. */
@Component
@RequiredArgsConstructor
public class OutlineHeldResources implements HeldResources {
    private final PublicApiUrls urls;

    @Override
    public IntegrationKind kind() {
        return IntegrationKind.OUTLINE;
    }

    @Override
    public List<Resource> of(
            @Nullable String instanceKey, ConnectionConfig config, @Nullable CredentialBundle credential) {
        var outline = (OutlineConfig) config;
        if (outline.webhookSubscriptionId() == null || outline.serverUrl() == null) return List.of();
        String route = outline.webhookRoute();
        String hash = route != null && route.indexOf('/') > 0
                ? ProviderResourceAdapter.fingerprint(
                        OutlineDeliveryUrl.of(urls, route).value())
                : null;
        return List.of(new Resource(
                IntegrationKind.OUTLINE,
                ScmOrigin.of(outline.serverUrl()).orElseThrow(),
                ResourceType.SUBSCRIPTION,
                "",
                outline.webhookSubscriptionId(),
                hash));
    }

    /** Outline gives each subscription one ID, so a subscription has one exact identity. */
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
        return ScmOrigin.of(((OutlineConfig) config).serverUrl())
                .filter(target.origin()::equals)
                .flatMap(origin -> stored.get());
    }
}

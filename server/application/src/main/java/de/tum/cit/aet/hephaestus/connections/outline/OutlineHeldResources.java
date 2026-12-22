package de.tum.cit.aet.hephaestus.connections.outline;

import de.tum.cit.aet.hephaestus.accounts.identity.spi.IntegrationKind;
import de.tum.cit.aet.hephaestus.connections.api.ApiCredentialProvider.CredentialBundle;
import de.tum.cit.aet.hephaestus.connections.api.HookSet;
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
        return List.of();
    }

    @Override
    public Resource hook(ConnectionConfig config, HookSet set, HookSet.Hook hook) {
        return new Resource(
                IntegrationKind.OUTLINE,
                ScmOrigin.of(((OutlineConfig) config).serverUrl()).orElseThrow(),
                ResourceType.SUBSCRIPTION,
                "",
                hook.nativeId(),
                hook.ownershipHash() == null ? routeOwnership(set.route()) : hook.ownershipHash());
    }

    /** The ownership of a subscription from before its URL was recorded: the URL of its route at this server. */
    private @Nullable String routeOwnership(@Nullable String route) {
        return route != null && route.indexOf('/') > 0
                ? ProviderResourceAdapter.fingerprint(OutlineDeliveryUrl.of(urls, route).value())
                : null;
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

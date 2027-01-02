package de.tum.cit.aet.hephaestus.context.integrations.outline.connections.connection;

import de.tum.cit.aet.hephaestus.accounts.identities.spi.IntegrationKind;
import de.tum.cit.aet.hephaestus.context.connections.integrations.ConnectionConfig;
import de.tum.cit.aet.hephaestus.context.connections.integrations.CredentialBundle;
import de.tum.cit.aet.hephaestus.context.connections.integrations.HeldResources;
import de.tum.cit.aet.hephaestus.context.connections.integrations.ProviderResource;
import de.tum.cit.aet.hephaestus.context.connections.integrations.ProviderResource.ResourceType;
import de.tum.cit.aet.hephaestus.context.connections.integrations.WebhookSet;
import de.tum.cit.aet.hephaestus.context.integrations.outline.sync.webhooks.ingress.OutlineWebhookUrl;
import de.tum.cit.aet.hephaestus.platform.security.PublicApiUrls;
import de.tum.cit.aet.hephaestus.platform.security.ScmOrigin;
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
    public List<ProviderResource> of(ConnectionConfig config, @Nullable CredentialBundle credential) {
        return List.of();
    }

    @Override
    public ProviderResource hook(ConnectionConfig config, WebhookSet set, WebhookSet.Hook hook) {
        return new ProviderResource(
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
                ? ProviderResource.fingerprint(OutlineWebhookUrl.of(urls, route).value())
                : null;
    }

    /** Outline gives each subscription one ID, so a subscription has one exact identity. */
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
        return ScmOrigin.of(((OutlineConfig) config).serverUrl())
                .filter(target.origin()::equals)
                .flatMap(origin -> stored.get());
    }
}

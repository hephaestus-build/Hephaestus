package de.tum.cit.aet.hephaestus.context.integrations.figma.connections.connection;

import de.tum.cit.aet.hephaestus.accounts.identities.spi.IntegrationKind;
import de.tum.cit.aet.hephaestus.context.connections.integrations.ConnectionConfig;
import de.tum.cit.aet.hephaestus.context.connections.integrations.CredentialBundle;
import de.tum.cit.aet.hephaestus.context.connections.integrations.CredentialBundle.OAuthToken;
import de.tum.cit.aet.hephaestus.context.connections.integrations.HeldResources;
import de.tum.cit.aet.hephaestus.context.connections.integrations.ProviderResource;
import de.tum.cit.aet.hephaestus.context.connections.integrations.ProviderResource.ResourceType;
import de.tum.cit.aet.hephaestus.context.connections.integrations.WebhookSet;
import de.tum.cit.aet.hephaestus.context.integrations.figma.connections.FigmaApi;
import java.util.List;
import java.util.Objects;
import java.util.Optional;
import java.util.function.Supplier;
import org.jspecify.annotations.Nullable;
import org.springframework.stereotype.Component;

@Component
public final class FigmaHeldResources implements HeldResources {
    @Override
    public IntegrationKind kind() {
        return IntegrationKind.FIGMA;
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
    public ProviderResource hook(ConnectionConfig config, WebhookSet set, WebhookSet.Hook hook) {
        return new ProviderResource(
                kind(),
                FigmaApi.ORIGIN.toString(),
                ResourceType.SUBSCRIPTION,
                Objects.requireNonNull(hook.subscription()),
                hook.nativeId(),
                hook.ownershipHash());
    }

    @Override
    public Optional<CredentialBundle> removalCredential(
            ProviderResource target, ConnectionConfig config, Supplier<Optional<CredentialBundle>> stored) {
        if (!kind().equals(target.kind())
                || !FigmaApi.ORIGIN.toString().equals(target.origin())
                || !(config instanceof FigmaConfig selected)) return Optional.empty();
        return stored.get()
                .filter(grant ->
                        grant instanceof OAuthToken token && token.appId().equals(selected.oauthAppId()));
    }
}

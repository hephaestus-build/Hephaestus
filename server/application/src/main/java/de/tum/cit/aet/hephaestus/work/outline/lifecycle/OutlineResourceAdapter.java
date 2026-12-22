package de.tum.cit.aet.hephaestus.work.outline.lifecycle;

import de.tum.cit.aet.hephaestus.accounts.identity.spi.IntegrationKind;
import de.tum.cit.aet.hephaestus.connections.api.ApiCredentialProvider.BearerToken;
import de.tum.cit.aet.hephaestus.connections.api.ApiCredentialProvider.CredentialBundle;
import de.tum.cit.aet.hephaestus.connections.outline.OutlineWebhookClient;
import de.tum.cit.aet.hephaestus.connections.provider.ProviderResourceAdapter;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import java.util.List;
import java.util.Objects;
import java.util.function.BooleanSupplier;
import org.jspecify.annotations.Nullable;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.stereotype.Component;

@Component
@ConditionalOnServerRole
public class OutlineResourceAdapter implements ProviderResourceAdapter {
    private final ObjectProvider<OutlineWebhookClient> clients;

    public OutlineResourceAdapter(ObjectProvider<OutlineWebhookClient> clients) {
        this.clients = clients;
    }

    @Override
    public IntegrationKind kind() {
        return IntegrationKind.OUTLINE;
    }

    @Override
    public Removal remove(Resource resource, @Nullable CredentialBundle credential, BooleanSupplier beforeDispatch) {
        OutlineWebhookClient client = clients.getIfAvailable();
        if (client == null || !(credential instanceof BearerToken bearer)) return Removal.NEEDS_AUTHORIZATION;
        var target = client.listWebhookSubscriptions(resource.origin(), bearer.token()).stream()
                .filter(subscription -> resource.resourceId().equals(subscription.getId()))
                .findFirst();
        if (target.isEmpty()) return Removal.VERIFIED_ABSENT;
        if (resource.ownershipHash() == null || target.get().getUrl() == null) return Removal.NEEDS_AUTHORIZATION;
        if (!resource.ownershipHash()
                .equals(ProviderResourceAdapter.fingerprint(target.get().getUrl()))) return Removal.DIFFERENT_OWNER;
        if (!beforeDispatch.getAsBoolean()) return Removal.CANCELLED;
        boolean completed = client.deleteWebhookSubscription(resource.origin(), bearer.token(), resource.resourceId());
        return completed ? Removal.TERMINAL_SUCCESS : Removal.AWAITING_CONFIRMATION;
    }

    @Override
    public List<Resource> discoverRegistration(Resource registration, @Nullable CredentialBundle credential) {
        OutlineWebhookClient client = clients.getIfAvailable();
        if (client == null || !(credential instanceof BearerToken bearer)) return List.of();
        return client.listWebhookSubscriptions(registration.origin(), bearer.token()).stream()
                .filter(subscription -> ("Hephaestus documentation sync [" + registration.resourceId() + "]")
                                .equals(subscription.getName())
                        && subscription.getUrl() != null
                        && registration.ownershipHash() != null
                        && registration
                                .ownershipHash()
                                .equals(ProviderResourceAdapter.fingerprint(subscription.getUrl())))
                .map(subscription -> new Resource(
                        kind(),
                        registration.origin(),
                        ResourceType.SUBSCRIPTION,
                        "",
                        Objects.requireNonNull(subscription.getId()),
                        registration.ownershipHash()))
                .toList();
    }
}

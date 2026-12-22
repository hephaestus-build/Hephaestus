package de.tum.cit.aet.hephaestus.connections.outline;

import de.tum.cit.aet.hephaestus.accounts.identity.spi.IntegrationKind;
import de.tum.cit.aet.hephaestus.connections.api.ApiCredentialProvider.BearerToken;
import de.tum.cit.aet.hephaestus.connections.api.ApiCredentialProvider.CredentialBundle;
import de.tum.cit.aet.hephaestus.connections.provider.ProviderResourceAdapter;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import de.tum.cit.aet.hephaestus.platform.web.PublicApiUrls;
import java.util.List;
import java.util.Objects;
import java.util.function.BooleanSupplier;
import org.jspecify.annotations.Nullable;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.stereotype.Component;
import org.springframework.web.reactive.function.client.WebClientResponseException;

@Component
@ConditionalOnServerRole
public class OutlineResourceAdapter implements ProviderResourceAdapter {
    private final ObjectProvider<OutlineWebhookClient> clients;
    private final PublicApiUrls urls;

    public OutlineResourceAdapter(ObjectProvider<OutlineWebhookClient> clients, PublicApiUrls urls) {
        this.clients = clients;
        this.urls = urls;
    }

    @Override
    public IntegrationKind kind() {
        return IntegrationKind.OUTLINE;
    }

    @Override
    public Removal remove(Resource resource, @Nullable CredentialBundle credential, BooleanSupplier beforeDispatch) {
        OutlineWebhookClient client = clients.getIfAvailable();
        if (client == null || !(credential instanceof BearerToken bearer)) return Removal.NEEDS_AUTHORIZATION;
        try {
            return remove(client, resource, bearer, beforeDispatch);
        } catch (OutlineApiException failure) {
            return refusesCredential(failure) ? Removal.NEEDS_AUTHORIZATION : Removal.AWAITING_CONFIRMATION;
        }
    }

    /** Outline answers 401 for a dead key and 403 for one that must not make the call. */
    private static boolean refusesCredential(OutlineApiException failure) {
        return failure.getCause() instanceof WebClientResponseException answer
                && (answer.getStatusCode().value() == 401
                        || answer.getStatusCode().value() == 403);
    }

    private Removal remove(
            OutlineWebhookClient client, Resource resource, BearerToken bearer, BooleanSupplier beforeDispatch) {
        var target = client.listWebhookSubscriptions(resource.origin(), bearer.token()).stream()
                .filter(subscription -> resource.resourceId().equals(subscription.getId()))
                .findFirst();
        if (target.isEmpty()) return Removal.VERIFIED_ABSENT;
        String url = target.get().getUrl();
        if (url == null) return Removal.NEEDS_AUTHORIZATION;
        // An old subscription has no recorded hash, and the one derived from this server's address cannot match there.
        if (!urls.hasOwnOrigin(url)) return Removal.ADMIN_CONFIRMATION;
        if (resource.ownershipHash() == null) return Removal.NEEDS_AUTHORIZATION;
        if (!resource.ownershipHash().equals(ProviderResourceAdapter.fingerprint(url))) return Removal.DIFFERENT_OWNER;
        if (!beforeDispatch.getAsBoolean()) return Removal.CANCELLED;
        boolean completed = client.deleteWebhookSubscription(resource.origin(), bearer.token(), resource.resourceId());
        return completed ? Removal.TERMINAL_SUCCESS : Removal.AWAITING_CONFIRMATION;
    }

    @Override
    public Discovery discoverRegistration(Resource registration, @Nullable CredentialBundle credential) {
        OutlineWebhookClient client = clients.getIfAvailable();
        if (client == null || !(credential instanceof BearerToken bearer)) return new Discovery.NotAuthorized();
        try {
            return new Discovery.Found(created(client, registration, bearer));
        } catch (OutlineApiException failure) {
            return refusesCredential(failure) ? new Discovery.NotAuthorized() : new Discovery.Unconfirmed();
        }
    }

    private List<Resource> created(OutlineWebhookClient client, Resource registration, BearerToken bearer) {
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

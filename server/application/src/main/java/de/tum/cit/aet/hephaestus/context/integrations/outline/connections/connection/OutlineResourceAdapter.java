package de.tum.cit.aet.hephaestus.context.integrations.outline.connections.connection;

import de.tum.cit.aet.hephaestus.accounts.identities.spi.IntegrationKind;
import de.tum.cit.aet.hephaestus.context.connections.connection.RemovalCredentials;
import de.tum.cit.aet.hephaestus.context.connections.integrations.CredentialBundle.BearerToken;
import de.tum.cit.aet.hephaestus.context.connections.integrations.InstanceWebhooks;
import de.tum.cit.aet.hephaestus.context.connections.integrations.ProviderReply.ThrottleException;
import de.tum.cit.aet.hephaestus.context.connections.integrations.ProviderResource;
import de.tum.cit.aet.hephaestus.context.connections.integrations.ProviderResource.ResourceType;
import de.tum.cit.aet.hephaestus.context.connections.integrations.ProviderResourceAdapter;
import de.tum.cit.aet.hephaestus.context.connections.integrations.WorkspaceConnectionRef;
import de.tum.cit.aet.hephaestus.context.integrations.outline.connections.contract.OutlineApiException;
import de.tum.cit.aet.hephaestus.context.integrations.outline.sync.webhooks.ingress.OutlineWebhookClient;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import de.tum.cit.aet.hephaestus.platform.security.PublicApiUrls;
import java.util.List;
import java.util.Objects;
import java.util.function.BooleanSupplier;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.stereotype.Component;
import org.springframework.web.reactive.function.client.WebClientResponseException;

@Component
@ConditionalOnServerRole
public class OutlineResourceAdapter implements ProviderResourceAdapter {
    private final ObjectProvider<OutlineWebhookClient> clients;
    private final RemovalCredentials credentials;
    private final PublicApiUrls urls;
    private final InstanceWebhooks webhooks;

    public OutlineResourceAdapter(
            ObjectProvider<OutlineWebhookClient> clients,
            RemovalCredentials credentials,
            PublicApiUrls urls,
            InstanceWebhooks webhooks) {
        this.clients = clients;
        this.credentials = credentials;
        this.urls = urls;
        this.webhooks = webhooks;
    }

    @Override
    public IntegrationKind kind() {
        return IntegrationKind.OUTLINE;
    }

    @Override
    public Removal remove(
            ProviderResource resource, List<WorkspaceConnectionRef> owners, BooleanSupplier beforeDispatch) {
        OutlineWebhookClient client = clients.getIfAvailable();
        if (client == null
                || !(credentials.removalCredential(resource, owners).orElse(null) instanceof BearerToken bearer))
            return Removal.NEEDS_AUTHORIZATION;
        try {
            return remove(client, resource, bearer, beforeDispatch);
        } catch (OutlineApiException failure) {
            return refusesCredential(failure) ? Removal.NEEDS_AUTHORIZATION : Removal.AWAITING_CONFIRMATION;
        } catch (ThrottleException limited) {
            return Removal.AWAITING_CONFIRMATION;
        }
    }

    /** Outline answers 401 for a dead key and 403 for one that must not make the call. */
    private static boolean refusesCredential(OutlineApiException failure) {
        return failure.getCause() instanceof WebClientResponseException answer
                && (answer.getStatusCode().value() == 401
                        || answer.getStatusCode().value() == 403);
    }

    private Removal remove(
            OutlineWebhookClient client,
            ProviderResource resource,
            BearerToken bearer,
            BooleanSupplier beforeDispatch) {
        var target = client.listWebhookSubscriptions(resource.origin(), bearer.token()).stream()
                .filter(subscription -> resource.resourceId().equals(subscription.id()))
                .findFirst();
        if (target.isEmpty()) return Removal.VERIFIED_ABSENT;
        String url = target.get().url();
        if (url == null) return Removal.NEEDS_AUTHORIZATION;
        if (!webhooks.isRemovable(url)) return Removal.ADMIN_CONFIRMATION;
        String recorded = resource.ownershipHash();
        if (recorded == null) return Removal.NEEDS_AUTHORIZATION;
        // A subscription from before its URL was recorded has the hash of its route at this server's address. After a
        // move it still posts to the same route at the old one.
        boolean owned = recorded.equals(ProviderResource.fingerprint(url))
                || recorded.equals(ProviderResource.fingerprint(urls.atOwnOrigin(url)));
        if (!owned) return Removal.DIFFERENT_OWNER;
        if (!beforeDispatch.getAsBoolean()) return Removal.CANCELLED;
        boolean completed = client.deleteWebhookSubscription(resource.origin(), bearer.token(), resource.resourceId());
        return completed ? Removal.TERMINAL_SUCCESS : Removal.AWAITING_CONFIRMATION;
    }

    @Override
    public Discovery discoverRegistration(ProviderResource registration, List<WorkspaceConnectionRef> owners) {
        OutlineWebhookClient client = clients.getIfAvailable();
        if (client == null
                || !(credentials.removalCredential(registration, owners).orElse(null) instanceof BearerToken bearer))
            return new Discovery.NotAuthorized();
        try {
            return new Discovery.Found(created(client, registration, bearer));
        } catch (OutlineApiException failure) {
            return refusesCredential(failure) ? new Discovery.NotAuthorized() : new Discovery.Unconfirmed();
        } catch (ThrottleException limited) {
            return new Discovery.Unconfirmed();
        }
    }

    private List<ProviderResource> created(
            OutlineWebhookClient client, ProviderResource registration, BearerToken bearer) {
        return client.listWebhookSubscriptions(registration.origin(), bearer.token()).stream()
                .filter(subscription -> ("Hephaestus documentation sync [" + registration.resourceId() + "]")
                                .equals(subscription.name())
                        && subscription.url() != null
                        && registration.ownershipHash() != null
                        && registration.ownershipHash().equals(ProviderResource.fingerprint(subscription.url())))
                .map(subscription -> new ProviderResource(
                        kind(),
                        registration.origin(),
                        ResourceType.SUBSCRIPTION,
                        "",
                        Objects.requireNonNull(subscription.id()),
                        registration.ownershipHash()))
                .toList();
    }
}

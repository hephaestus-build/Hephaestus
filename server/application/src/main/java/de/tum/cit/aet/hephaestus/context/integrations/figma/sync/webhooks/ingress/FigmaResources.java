package de.tum.cit.aet.hephaestus.context.integrations.figma.sync.webhooks.ingress;

import de.tum.cit.aet.hephaestus.accounts.identities.spi.IntegrationKind;
import de.tum.cit.aet.hephaestus.context.connections.connection.RemovalCredentials;
import de.tum.cit.aet.hephaestus.context.connections.integrations.CredentialBundle.OAuthToken;
import de.tum.cit.aet.hephaestus.context.connections.integrations.InstanceWebhooks;
import de.tum.cit.aet.hephaestus.context.connections.integrations.ProviderResource;
import de.tum.cit.aet.hephaestus.context.connections.integrations.ProviderResource.ResourceType;
import de.tum.cit.aet.hephaestus.context.connections.integrations.ProviderResourceAdapter;
import de.tum.cit.aet.hephaestus.context.connections.integrations.WorkspaceConnectionRef;
import de.tum.cit.aet.hephaestus.context.integrations.figma.connections.FigmaApi.Failure;
import de.tum.cit.aet.hephaestus.context.integrations.figma.connections.FigmaApi.Reason;
import de.tum.cit.aet.hephaestus.context.integrations.figma.connections.client.FigmaWebhookClient;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import java.util.List;
import java.util.function.BooleanSupplier;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.stereotype.Component;

@Component
@ConditionalOnServerRole
record FigmaResources(
        ObjectProvider<RemovalCredentials> credentials, InstanceWebhooks instance, FigmaWebhookClient client)
        implements ProviderResourceAdapter {
    @Override
    public IntegrationKind kind() {
        return IntegrationKind.FIGMA;
    }

    @Override
    public Removal remove(
            ProviderResource resource, List<WorkspaceConnectionRef> owners, BooleanSupplier beforeDispatch) {
        if (resource.type() != ResourceType.SUBSCRIPTION
                || resource.ownershipHash() == null
                || !(credentials.getObject().removalCredential(resource, owners).orElse(null)
                        instanceof OAuthToken token)) return Removal.NEEDS_AUTHORIZATION;
        try {
            var live = client.read(token, resource.resourceId());
            String url = live.path("endpoint").asString("");
            if (!resource.resourceId().equals(FigmaWebhookClient.id(live))
                    || !resource.ownershipHash().equals(ProviderResource.fingerprint(url))
                    || !FigmaWebhookClient.Context.of(resource.parentId()).matches(live))
                return Removal.DIFFERENT_OWNER;
            if (!instance.isRemovable(url)) return Removal.ADMIN_CONFIRMATION;
            if (!beforeDispatch.getAsBoolean()) return Removal.CANCELLED;
            client.delete(token, resource.resourceId());
            return Removal.TERMINAL_SUCCESS;
        } catch (Failure failed) {
            if (failed.reason() == Reason.MISSING) return Removal.VERIFIED_ABSENT;
            return failed.reason() == Reason.REFUSED ? Removal.NEEDS_AUTHORIZATION : Removal.AWAITING_CONFIRMATION;
        }
    }

    @Override
    public Discovery discoverRegistration(ProviderResource registration, List<WorkspaceConnectionRef> owners) {
        if (registration.ownershipHash() == null
                || !(credentials
                                .getObject()
                                .removalCredential(registration, owners)
                                .orElse(null)
                        instanceof OAuthToken token)) return new Discovery.NotAuthorized();
        try {
            var matches = client.list(token, FigmaWebhookClient.Context.of(registration.parentId())).stream()
                    .filter(hook -> ProviderResource.fingerprint(
                                    hook.path("endpoint").asString(""))
                            .equals(registration.ownershipHash()))
                    .map(hook -> new ProviderResource(
                            kind(),
                            registration.origin(),
                            ResourceType.SUBSCRIPTION,
                            registration.parentId(),
                            FigmaWebhookClient.id(hook),
                            registration.ownershipHash()))
                    .toList();
            return new Discovery.Found(matches);
        } catch (Failure failed) {
            return failed.reason() == Reason.REFUSED ? new Discovery.NotAuthorized() : new Discovery.Unconfirmed();
        }
    }
}

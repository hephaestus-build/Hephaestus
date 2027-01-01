package de.tum.cit.aet.hephaestus.connections.integrations.figma.webhook;

import de.tum.cit.aet.hephaestus.accounts.identity.spi.IntegrationKind;
import de.tum.cit.aet.hephaestus.connections.connection.RemovalCredentials;
import de.tum.cit.aet.hephaestus.connections.integrations.ConnectionConfig;
import de.tum.cit.aet.hephaestus.connections.integrations.CredentialBundle;
import de.tum.cit.aet.hephaestus.connections.integrations.CredentialBundle.OAuthToken;
import de.tum.cit.aet.hephaestus.connections.integrations.HeldResources;
import de.tum.cit.aet.hephaestus.connections.integrations.InstanceWebhooks;
import de.tum.cit.aet.hephaestus.connections.integrations.ProviderResource;
import de.tum.cit.aet.hephaestus.connections.integrations.ProviderResource.ResourceType;
import de.tum.cit.aet.hephaestus.connections.integrations.ProviderResourceAdapter;
import de.tum.cit.aet.hephaestus.connections.integrations.WebhookSet;
import de.tum.cit.aet.hephaestus.connections.integrations.WorkspaceConnectionRef;
import de.tum.cit.aet.hephaestus.connections.integrations.figma.FigmaApi;
import de.tum.cit.aet.hephaestus.connections.integrations.figma.FigmaApi.Failure;
import de.tum.cit.aet.hephaestus.connections.integrations.figma.FigmaApi.Reason;
import de.tum.cit.aet.hephaestus.connections.integrations.figma.connection.FigmaConfig;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import java.util.List;
import java.util.Objects;
import java.util.Optional;
import java.util.function.BooleanSupplier;
import java.util.function.Supplier;
import org.jspecify.annotations.Nullable;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.stereotype.Component;

@Component
@ConditionalOnServerRole
record FigmaResources(ObjectProvider<RemovalCredentials> credentials, InstanceWebhooks instance, FigmaWebhookClient client)
        implements HeldResources, ProviderResourceAdapter {
    @Override public IntegrationKind kind() { return IntegrationKind.FIGMA; }
    @Override public List<ProviderResource> of(ConnectionConfig config,@Nullable CredentialBundle credential) { return List.of(); }
    @Override public List<ProviderResource> lessExact(ProviderResource resource) { return List.of(); }
    @Override public boolean overlaps(ProviderResource owned,ProviderResource target) { return false; }
    @Override public ProviderResource hook(ConnectionConfig config,WebhookSet set,WebhookSet.Hook hook) {
        return new ProviderResource(kind(),FigmaApi.ORIGIN.toString(),ResourceType.SUBSCRIPTION,
                Objects.requireNonNull(hook.subscription()),hook.nativeId(),hook.ownershipHash());
    }

    @Override public Optional<CredentialBundle> removalCredential(ProviderResource target,ConnectionConfig config,
            Supplier<Optional<CredentialBundle>> stored) {
        if (!kind().equals(target.kind()) || !FigmaApi.ORIGIN.toString().equals(target.origin()) || !(config instanceof FigmaConfig selected))
            return Optional.empty();
        return stored.get().filter(grant -> grant instanceof OAuthToken token && token.appId().equals(selected.oauthAppId()));
    }

    @Override public Removal remove(ProviderResource resource,List<WorkspaceConnectionRef> owners,BooleanSupplier beforeDispatch) {
        if (resource.type()!=ResourceType.SUBSCRIPTION || resource.ownershipHash()==null
                || !(credentials.getObject().removalCredential(resource,owners).orElse(null) instanceof OAuthToken token))
            return Removal.NEEDS_AUTHORIZATION;
        try {
            var live = client.read(token,resource.resourceId());
            String url = live.path("endpoint").asString("");
            if (!resource.resourceId().equals(FigmaWebhookClient.id(live))
                    || !resource.ownershipHash().equals(ProviderResource.fingerprint(url))
                    || !FigmaWebhookClient.Context.of(resource.parentId()).matches(live)) return Removal.DIFFERENT_OWNER;
            if (!instance.isRemovable(url)) return Removal.ADMIN_CONFIRMATION;
            if (!beforeDispatch.getAsBoolean()) return Removal.CANCELLED;
            client.delete(token,resource.resourceId());
            return Removal.TERMINAL_SUCCESS;
        } catch (Failure failed) {
            if (failed.reason()==Reason.MISSING) return Removal.VERIFIED_ABSENT;
            return failed.reason()==Reason.REFUSED ? Removal.NEEDS_AUTHORIZATION : Removal.AWAITING_CONFIRMATION;
        }
    }

    @Override public Discovery discoverRegistration(ProviderResource registration,List<WorkspaceConnectionRef> owners) {
        if (registration.ownershipHash()==null
                || !(credentials.getObject().removalCredential(registration,owners).orElse(null) instanceof OAuthToken token))
            return new Discovery.NotAuthorized();
        try {
            var matches = client.list(token,FigmaWebhookClient.Context.of(registration.parentId())).stream()
                    .filter(hook -> ProviderResource.fingerprint(hook.path("endpoint").asString("")).equals(registration.ownershipHash()))
                    .map(hook -> new ProviderResource(kind(),registration.origin(),ResourceType.SUBSCRIPTION,registration.parentId(),
                            FigmaWebhookClient.id(hook),registration.ownershipHash())).toList();
            return new Discovery.Found(matches);
        } catch (Failure failed) {
            return failed.reason()==Reason.REFUSED ? new Discovery.NotAuthorized() : new Discovery.Unconfirmed();
        }
    }
}

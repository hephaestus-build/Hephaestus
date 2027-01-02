package de.tum.cit.aet.hephaestus.context.integrations.figma.sync.webhooks.ingress;

import de.tum.cit.aet.hephaestus.accounts.identities.spi.IntegrationKind;
import de.tum.cit.aet.hephaestus.context.connections.connection.ConnectionEndedException;
import de.tum.cit.aet.hephaestus.context.connections.connection.ConnectionFencingToken;
import de.tum.cit.aet.hephaestus.context.connections.connection.StoredCredentials;
import de.tum.cit.aet.hephaestus.context.connections.connection.WebhookRegistrar;
import de.tum.cit.aet.hephaestus.context.connections.contract.ConnectionPurpose;
import de.tum.cit.aet.hephaestus.context.connections.integrations.CredentialBundle.OAuthToken;
import de.tum.cit.aet.hephaestus.context.connections.integrations.InstanceWebhooks;
import de.tum.cit.aet.hephaestus.context.connections.integrations.ProviderResource;
import de.tum.cit.aet.hephaestus.context.connections.integrations.Requests.Receiver;
import de.tum.cit.aet.hephaestus.context.connections.integrations.WebhookSet;
import de.tum.cit.aet.hephaestus.context.connections.integrations.WebhookSetup;
import de.tum.cit.aet.hephaestus.context.integrations.figma.connections.FigmaApi;
import de.tum.cit.aet.hephaestus.context.integrations.figma.connections.FigmaApi.Failure;
import de.tum.cit.aet.hephaestus.context.integrations.figma.connections.FigmaScopes;
import de.tum.cit.aet.hephaestus.context.integrations.figma.connections.client.FigmaWebhookClient;
import de.tum.cit.aet.hephaestus.context.integrations.figma.connections.connection.FigmaConfig;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import de.tum.cit.aet.hephaestus.platform.security.PublicApiUrls;
import java.time.Duration;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.TreeSet;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.context.event.EventListener;
import org.springframework.stereotype.Component;

@Component
@ConditionalOnServerRole
@RequiredArgsConstructor
class FigmaWebhookSetup implements WebhookSetup {
    private final FigmaScopes scopes;
    private final FigmaDeliveries deliveries;
    private final StoredCredentials credentials;
    private final FigmaWebhookClient client;
    private final PublicApiUrls urls;
    private final InstanceWebhooks instance;
    private final ObjectProvider<WebhookRegistrar> registrar;

    @Override
    public IntegrationKind kind() {
        return IntegrationKind.FIGMA;
    }

    @Override
    public boolean isConfigured() {
        return deliveries.signingKey().isPresent();
    }

    @EventListener
    void selectionChanged(FigmaScopes.Changed changed) {
        var receiver = changed.receiver();
        if (isConfigured() && instance.providerChangesAllowed())
            registrar.getObject().check(receiver.workspaceId(), receiver.connectionId(), this, true, Duration.ZERO);
    }

    private Set<String> wanted(Binding binding) {
        var expected = new TreeSet<String>();
        scopes.selected(new Receiver(binding.ref().workspaceId(), binding.ref().connectionId()))
                .forEach((id, scope) -> {
                    expected.add(id + "/" + scope + "/FILE_UPDATE");
                    expected.add(id + "/" + scope + "/FILE_COMMENT");
                });
        return expected;
    }

    @Override
    public boolean isCurrent(Binding binding, WebhookSet.Hook webhook) {
        var route = binding.stored().route();
        return route != null
                && webhook.subscription() != null
                && deliveries
                        .signingKey()
                        .filter(key -> route.startsWith(key.id() + "/"))
                        .isPresent();
    }

    @Override
    public Optional<Boolean> subscriptionsComplete(Binding binding) {
        var remaining = wanted(binding);
        for (var hook : binding.stored().hooks()) {
            if (!isCurrent(binding, hook) || !remaining.remove(hook.subscription())) return Optional.of(false);
        }
        return Optional.of(remaining.isEmpty());
    }

    private Optional<OAuthToken> token(Binding binding) {
        var ref = binding.ref();
        if (!(binding.config() instanceof FigmaConfig config)) return Optional.empty();
        var expected = new ConnectionFencingToken(
                ref.connectionId(), ref.kind(), binding.lifecycleGeneration(), binding.credentialsGeneration());
        try {
            var stored =
                    credentials.require(ref.workspaceId(), expected, IntegrationKind.FIGMA, ConnectionPurpose.WORK);
            return stored.token() instanceof OAuthToken grant && grant.appId().equals(config.oauthAppId())
                    ? Optional.of(grant)
                    : Optional.empty();
        } catch (ConnectionEndedException ended) {
            return Optional.empty();
        }
    }

    @Override
    public Plan plan(Binding binding, boolean readBack) {
        var token = token(binding);
        if (token.isEmpty() || !isConfigured()) return new Plan.Keep(WebhookSetup.Reason.NOT_USABLE);
        var key = deliveries.signingKey().orElseThrow();
        var needed = wanted(binding);
        var keep = new HashSet<UUID>();
        for (var hook : binding.stored().hooks()) {
            try {
                var live = client.read(token.orElseThrow(), hook.nativeId());
                String endpoint = live.path("endpoint").asString("");
                if (!hook.nativeId().equals(FigmaWebhookClient.id(live))
                        || !ProviderResource.fingerprint(endpoint).equals(hook.ownershipHash()))
                    return new Plan.Keep(WebhookSetup.Reason.OTHER_PUBLIC_ADDRESS);
                instance.decideBy(endpoint);
                if (!instance.recognizes(endpoint)) return new Plan.Keep(WebhookSetup.Reason.OTHER_PUBLIC_ADDRESS);
                if (isCurrent(binding, hook)
                        && "ACTIVE".equals(live.path("status").asString(""))
                        && FigmaWebhookClient.Context.of(Objects.requireNonNull(hook.subscription()))
                                .matches(live)
                        && needed.remove(hook.subscription())) keep.add(hook.id());
            } catch (Failure failed) {
                if (failed.reason() != FigmaApi.Reason.MISSING)
                    return new Plan.Keep(
                            failed.reason() == FigmaApi.Reason.REFUSED
                                    ? WebhookSetup.Reason.REFUSED
                                    : WebhookSetup.Reason.NO_ANSWER);
            }
        }
        UUID registration = keep.isEmpty()
                ? UUID.randomUUID()
                : Objects.requireNonNull(binding.stored().registration());
        String route = key.id() + "/" + registration;
        var create = new ArrayList<NewWebhook>();
        for (String subscription : needed) {
            UUID id = UUID.randomUUID();
            String endpoint = urls.originUri(
                            "/webhooks/figma/{key}/{registration}/{hook}",
                            key.id(),
                            registration.toString(),
                            id.toString())
                    .toString();
            create.add(
                    new NewWebhook(id, null, endpoint, FigmaDeliveries.passcode(key, route, id), route, subscription));
        }
        return new Plan.Change(registration, WebhookSet.Target.SUBSCRIPTION, create, keep, Set.of(), Map.of());
    }

    @Override
    public Creation create(Binding binding, NewWebhook webhook) {
        var token = token(binding);
        if (token.isEmpty() || !wanted(binding).contains(webhook.subscription()) || !instance.providerChangesAllowed())
            return new Creation.NotCreated(false);
        try {
            var created = client.create(token.orElseThrow(), webhook);
            if (!webhook.url().equals(created.path("endpoint").asString(""))
                    || !FigmaWebhookClient.Context.of(Objects.requireNonNull(webhook.subscription()))
                            .matches(created)) return new Creation.Unknown();
            return new Creation.Created(FigmaWebhookClient.id(created));
        } catch (Failure failed) {
            return failed.reason() == FigmaApi.Reason.REFUSED ? new Creation.NotCreated(true) : new Creation.Unknown();
        }
    }
}

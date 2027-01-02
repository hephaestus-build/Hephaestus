package de.tum.cit.aet.hephaestus.context.integrations.outline.sync.webhooks.ingress;

import de.tum.cit.aet.hephaestus.accounts.identities.spi.IntegrationKind;
import de.tum.cit.aet.hephaestus.context.connections.connection.ConnectionEndedException;
import de.tum.cit.aet.hephaestus.context.connections.integrations.CredentialBundle.BearerToken;
import de.tum.cit.aet.hephaestus.context.connections.integrations.InstanceWebhooks;
import de.tum.cit.aet.hephaestus.context.connections.integrations.ProviderReply.ThrottleException;
import de.tum.cit.aet.hephaestus.context.connections.integrations.WebhookSet;
import de.tum.cit.aet.hephaestus.context.connections.integrations.WebhookSet.Hook;
import de.tum.cit.aet.hephaestus.context.connections.integrations.WebhookSetup;
import de.tum.cit.aet.hephaestus.context.integrations.outline.connections.client.OutlineKeys;
import de.tum.cit.aet.hephaestus.context.integrations.outline.connections.connection.OutlineConnectionResolver;
import de.tum.cit.aet.hephaestus.context.integrations.outline.connections.contract.Outline.Access;
import de.tum.cit.aet.hephaestus.context.integrations.outline.connections.contract.OutlineApiException;
import de.tum.cit.aet.hephaestus.context.integrations.outline.connections.contract.OutlineWebhookClient;
import de.tum.cit.aet.hephaestus.context.integrations.outline.connections.contract.OutlineWebhookEvents;
import de.tum.cit.aet.hephaestus.context.integrations.outline.connections.contract.OutlineWebhookUrl;
import de.tum.cit.aet.hephaestus.platform.security.PublicApiUrls;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import org.jspecify.annotations.Nullable;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.stereotype.Component;
import org.springframework.web.reactive.function.client.WebClientResponseException;

/**
 * The webhook subscription of an Outline connection. Each one gets a new route ({@link OutlineWebhookSigningSecret}).
 * The route is stored with the subscription, and the signing secret is derived from it and never stored.
 *
 * <p>Outline disables a subscription after repeated delivery failures. Such a one, one that Outline no longer has, one
 * on the route of an earlier signing key, and one at another URL of this server are replaced.
 */
@Component
@RequiredArgsConstructor
@ConditionalOnProperty(name = "hephaestus.integration.outline.enabled", havingValue = "true", matchIfMissing = false)
public class OutlineWebhookSetup implements WebhookSetup {
    private static final Logger log = LoggerFactory.getLogger(OutlineWebhookSetup.class);

    /** Subscription display name in the owner's Outline settings. */
    private static final String SUBSCRIPTION_NAME = "Hephaestus documentation sync";

    /** Invalid request, unknown key, missing permission and unknown resource. A limit has its own exception. */
    private static final Set<Integer> REFUSALS = Set.of(400, 401, 403, 404);

    private final OutlineConnectionResolver access;
    private final OutlineKeys keys;
    private final OutlineWebhookClient client;
    private final OutlineWebhookSigningSecret secret;
    private final PublicApiUrls publicApiUrls;
    private final InstanceWebhooks instanceWebhooks;

    @Override
    public IntegrationKind kind() {
        return IntegrationKind.OUTLINE;
    }

    @Override
    public boolean isConfigured() {
        return secret.isConfigured();
    }

    @Override
    public boolean isCurrent(Binding binding, Hook webhook) {
        String route = binding.stored().route();
        return route != null && secret.isCurrent(route);
    }

    @Override
    public Plan plan(Binding binding, boolean readBack) {
        Access grant = grant(binding).orElse(null);
        String token = grant == null ? null : tokenOf(grant).orElse(null);
        if (grant == null || token == null) return new Plan.Keep(Reason.NOT_USABLE);
        Hook stored = binding.stored().single().orElse(null);
        if (stored == null) return Plan.Change.of(WebhookSet.Target.SUBSCRIPTION, subscription());

        var live =
                OutlineKeys.Attempt.call(keys, grant, () -> client.listWebhookSubscriptions(grant.serverUrl(), token))
                        .stream()
                        .filter(subscription -> stored.nativeId().equals(subscription.id()))
                        .findFirst();
        Set<UUID> delivering = Set.of();
        if (live.isPresent()) {
            String url = live.get().url();
            instanceWebhooks.decideBy(url);
            if (!instanceWebhooks.recognizes(url)) return new Plan.Keep(Reason.OTHER_PUBLIC_ADDRESS);
            String route = binding.stored().route();
            if (Boolean.TRUE.equals(live.get().deliversAllEvents()) && route != null && postsTo(route, url)) {
                if (secret.isCurrent(route)) return Plan.Change.nothing(WebhookSet.Target.SUBSCRIPTION);
                if (secret.isAccepted(route)) delivering = Set.of(stored.id());
            }
        }
        return new Plan.Change(
                UUID.randomUUID(),
                WebhookSet.Target.SUBSCRIPTION,
                List.of(subscription()),
                delivering,
                Set.of(),
                Map.of());
    }

    private boolean postsTo(String route, @Nullable String url) {
        return OutlineWebhookUrl.of(publicApiUrls, route).value().equals(url);
    }

    private NewWebhook subscription() {
        OutlineWebhookSigningSecret.Issued issued = secret.issue();
        return new NewWebhook(
                UUID.randomUUID(),
                null,
                OutlineWebhookUrl.of(publicApiUrls, issued.route()).value(),
                issued.signingSecret(),
                issued.route());
    }

    @Override
    public Creation create(Binding binding, NewWebhook webhook) {
        Access grant = grant(binding).orElse(null);
        String token = grant == null ? null : tokenOf(grant).orElse(null);
        if (grant == null || token == null) return new Creation.NotCreated(false);
        try {
            String id = OutlineKeys.Attempt.call(
                    keys,
                    grant,
                    () -> client.createWebhookSubscription(
                            grant.serverUrl(),
                            token,
                            SUBSCRIPTION_NAME + " [" + webhook.id() + "]",
                            webhook.url(),
                            webhook.secret(),
                            OutlineWebhookEvents.SUBSCRIBED_EVENTS));
            return id == null || id.isBlank() ? new Creation.Unknown() : new Creation.Created(id);
        } catch (ConnectionEndedException | ThrottleException notCreated) {
            return new Creation.NotCreated(false);
        } catch (OutlineApiException failure) {
            // Outline refuses before it stores a subscription. After another answer, such as a timeout, one can exist.
            if (failure.getCause() instanceof WebClientResponseException answer
                    && REFUSALS.contains(answer.getStatusCode().value())) {
                log.warn(
                        "Outline refused a webhook subscription: workspaceId={}, status={}",
                        binding.ref().workspaceId(),
                        answer.getStatusCode().value());
                return new Creation.NotCreated(false);
            }
            throw failure;
        }
    }

    /** The access of exactly this connection with this key. Another one must not get its subscription. */
    private Optional<Access> grant(Binding binding) {
        return access.find(binding.ref())
                .filter(grant -> grant.grant().lifecycleGeneration() == binding.lifecycleGeneration()
                        && grant.grant().credentialGeneration() == binding.credentialsGeneration());
    }

    /** Empty also when the connection ended or got another key since the grant was read. Then no request is sent. */
    private Optional<String> tokenOf(Access grant) {
        try {
            return keys.keyOf(grant).map(BearerToken::token);
        } catch (ConnectionEndedException ended) {
            return Optional.empty();
        }
    }
}

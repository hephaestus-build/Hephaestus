package de.tum.cit.aet.hephaestus.connections.outline;

import de.tum.cit.aet.hephaestus.accounts.identity.spi.IntegrationKind;
import de.tum.cit.aet.hephaestus.connections.api.ConnectionHookQueries;
import de.tum.cit.aet.hephaestus.connections.api.ConnectionQueries;
import de.tum.cit.aet.hephaestus.connections.api.HookSet;
import de.tum.cit.aet.hephaestus.connections.api.IntegrationAttention;
import de.tum.cit.aet.hephaestus.connections.api.IntegrationAttentionChangedEvent.Problem;
import de.tum.cit.aet.hephaestus.connections.api.IntegrationState;
import de.tum.cit.aet.hephaestus.connections.egress.InstallationWebhooks;
import de.tum.cit.aet.hephaestus.connections.outline.OutlineAccess.Grant;
import de.tum.cit.aet.hephaestus.connections.outline.client.model.OutlineWebhookSubscription;
import de.tum.cit.aet.hephaestus.connections.outline.metrics.OutlineMetrics;
import de.tum.cit.aet.hephaestus.platform.errors.PublicAddressNotConfirmedException;
import de.tum.cit.aet.hephaestus.platform.locks.ClusterLock;
import de.tum.cit.aet.hephaestus.platform.tenancy.WorkspaceAgnostic;
import de.tum.cit.aet.hephaestus.platform.web.PublicApiUrls;
import io.micrometer.core.instrument.Gauge;
import io.micrometer.core.instrument.MeterRegistry;
import java.time.Duration;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicInteger;
import net.javacrumbs.shedlock.spring.annotation.SchedulerLock;
import org.jspecify.annotations.Nullable;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.orm.ObjectOptimisticLockingFailureException;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import org.springframework.util.Assert;
import org.springframework.web.reactive.function.client.WebClientResponseException;

/**
 * Registers and tears down a workspace's Outline change-notification subscription. Runs at connect time and
 * as a self-heal inside every full reconcile, because Outline auto-disables a subscription after repeated
 * delivery failures. Each registration gets a new route ({@link OutlineRouteCredential}); the subscription id and
 * the route are stored as the connection's hook, and the signing secret is derived from the route, never stored.
 *
 * <p>Best-effort and never throws: without a routing key or token, or on any Outline-side failure, the
 * periodic reconcile remains the source of truth and a missing subscription only costs freshness.
 *
 * <p>The single seam through which a subscription id changes. The receiver reads the id from the connection when a
 * delivery arrives, so a stored id takes effect with the delivery after its commit.
 */
@Component
@ConditionalOnProperty(name = "hephaestus.integration.outline.enabled", havingValue = "true", matchIfMissing = false)
public class OutlineWebhookRegistrar implements OutlineSubscriptions {

    private static final Logger log = LoggerFactory.getLogger(OutlineWebhookRegistrar.class);

    /** Subscription display name in the owner's Outline settings. */
    private static final String SUBSCRIPTION_NAME = "Hephaestus documentation sync";

    /** Invalid request, unknown key, missing permission, unknown resource and rate limit. */
    private static final Set<Integer> REFUSALS = Set.of(400, 401, 403, 404, 429);

    private final OutlineAccess access;
    private final StoredOutlineSubscriptions subscriptions;
    private final OutlineWebhookClient outlineApiClient;
    private final OutlineRouteCredential credential;
    private final PublicApiUrls publicApiUrls;
    private final InstallationWebhooks webhooks;

    private final ConnectionQueries connections;

    private final ConnectionHookQueries hooks;

    private final IntegrationAttention attention;

    private final ClusterLock locks;

    /** How long a registration waits for another of the same workspace; one that waits longer is left to the heal. */
    private static final Duration REGISTRATION_WAIT = Duration.ofMinutes(1);

    /** ACTIVE connections whose subscription is missing or not on a current route, as of the last heal. */
    private final AtomicInteger unrouted = new AtomicInteger();

    public OutlineWebhookRegistrar(
            OutlineAccess access,
            StoredOutlineSubscriptions subscriptions,
            OutlineWebhookClient outlineApiClient,
            OutlineRouteCredential credential,
            PublicApiUrls publicApiUrls,
            InstallationWebhooks webhooks,
            ConnectionQueries connections,
            ConnectionHookQueries hooks,
            IntegrationAttention attention,
            ClusterLock locks,
            MeterRegistry meterRegistry) {
        this.access = access;
        this.subscriptions = subscriptions;
        this.outlineApiClient = outlineApiClient;
        this.credential = credential;
        this.publicApiUrls = publicApiUrls;
        this.webhooks = webhooks;
        this.connections = connections;
        this.hooks = hooks;
        this.attention = attention;
        this.locks = locks;
        Gauge.builder(OutlineMetrics.OUTLINE_WEBHOOK_SUBSCRIPTION_UNROUTED, unrouted, AtomicInteger::get)
                .description("ACTIVE Outline connections whose subscription is missing or not on a current route")
                .register(meterRegistry);
    }

    /**
     * Registers the subscription of every ACTIVE connection that has none on a current route: after an upgrade, a
     * routing key rotation, or a registration that failed. Runs at start and every 5 minutes until none is left, so no
     * full sync is needed. It cannot register while the workspace is not active.
     * {@code outline.webhook.subscription.unrouted} counts what is left.
     *
     * <p>While no public address is stored, it also reads the subscriptions on a current route, because the first one
     * that Outline reports decides the address ({@link InstallationWebhooks}).
     */
    @Scheduled(fixedDelayString = "PT5M", initialDelayString = "PT30S")
    @SchedulerLock(name = "outline-webhook-heal", lockAtMostFor = "PT15M", lockAtLeastFor = "PT1M")
    @WorkspaceAgnostic(
            "Heals the Outline subscription of every workspace; each registration is scoped to its workspace")
    public void healRoutes() {
        if (!credential.isConfigured()) {
            return;
        }
        int left = 0;
        for (long workspaceId :
                connections.findWorkspaceIdsByKindAndState(IntegrationKind.OUTLINE, IntegrationState.ACTIVE)) {
            try {
                boolean routed = hasCurrentRoute(workspaceId);
                if (!routed || webhooks.isUndecided()) {
                    ensureSubscription(workspaceId);
                }
                if (routed) {
                    continue;
                }
            } catch (RuntimeException e) {
                log.warn(
                        "outline.webhook: heal failed for workspaceId={}: {}",
                        workspaceId,
                        e.getClass().getSimpleName());
            }
            left++;
        }
        unrouted.set(left);
    }

    private boolean hasCurrentRoute(long workspaceId) {
        return connections
                .findActive(workspaceId, IntegrationKind.OUTLINE)
                .map(connection -> hooks.find(workspaceId, connection.id()).route())
                .filter(credential::isCurrent)
                .isPresent();
    }

    /**
     * Ensures the workspace has a live change-notification subscription. Without a stored id this
     * registers one (a quiet no-op when the integration has no routing key, no single usable Outline
     * connection, or no token). With a stored id it first reads the subscription upstream: gone,
     * {@code enabled=false} (Outline disables a subscription whose deliveries fail too often), posting to
     * another URL of this server, or on a route of a retired routing key is replaced: a new one is registered, and the
     * old one is marked for removal as the new one is stored. A failed registration keeps the old one. An unverifiable
     * upstream (listing failed) changes nothing. Neither does a subscription that posts to another public address: a
     * restored copy of the database holds the subscription, and the token, of the installation that it was copied from.
     * After an instance admin confirmed a move to this address, such a subscription is replaced.
     *
     * <p>Serialized per workspace on every server ({@link ClusterLock}): the heal, the activation listener and the
     * sync can reach the same route-less workspace at once, on one server or on two, and two registrations would leave
     * the loser's subscription upstream. A call that cannot take the lock leaves the workspace to the next heal.
     */
    @Override
    public void ensureSubscription(long workspaceId) {
        Assert.state(
                !TransactionSynchronizationManager.isActualTransactionActive(),
                "Provider calls require no active transaction");
        String skipped;
        try {
            skipped = locks.run("outline-subscription:" + workspaceId, REGISTRATION_WAIT, () -> ensure(workspaceId))
                    ? null
                    : "lockBusy";
        } catch (ClusterLock.UnavailableException e) {
            skipped = e.reason();
        } catch (PublicAddressNotConfirmedException e) {
            // Nothing was sent, and the connection has no problem: a check after the confirmation continues.
            skipped = "publicAddressNotConfirmed";
        }
        if (skipped != null) {
            log.warn("outline.webhook: subscription check skipped for workspaceId={}: reason={}", workspaceId, skipped);
        }
    }

    private void ensure(long workspaceId) {
        if (!credential.isConfigured()) {
            return;
        }
        var install = access.findActive(workspaceId).orElse(null);
        String token = install == null ? null : install.token().orElse(null);
        if (install == null || token == null) {
            return;
        }
        Grant grant = install.grant();
        HookSet stored = subscriptions.find(grant).orElse(null);
        if (stored == null) {
            return;
        }

        if (stored.single().isPresent()) {
            String storedId = stored.single().get().nativeId();
            if (!isReplaceable(grant, token, storedId, stored.route())) return;
            if (access.current(grant).isEmpty()) {
                // The connection or key changed. The heal checks the current one, but it skips a stored route that is
                // current: the next full sync checks that one.
                return;
            }
            log.info(
                    "outline.webhook: stored subscription {} is missing, disabled or off its current route for workspaceId={} — re-registering",
                    storedId,
                    workspaceId);
        }
        register(grant, token, stored);
    }

    /**
     * Whether a new subscription must take the place of the stored one: Outline does not have it or disabled it, or it
     * does not post to the current route. {@code false} also when Outline cannot be read, or when it posts to another
     * public address and no move was confirmed. While no address is stored, this subscription decides which one it is.
     */
    private boolean isReplaceable(Grant grant, String token, String subscriptionId, @Nullable String route) {
        Optional<OutlineWebhookSubscription> live;
        try {
            live =
                    grant
                            .call(access, () -> outlineApiClient.listWebhookSubscriptions(grant.serverUrl(), token))
                            .stream()
                            .filter(subscription -> subscriptionId.equals(subscription.getId()))
                            .findFirst();
        } catch (RuntimeException e) {
            log.warn(
                    "outline.webhook: could not verify subscription {}: {}",
                    subscriptionId,
                    e.getClass().getSimpleName());
            return false;
        }
        if (live.isEmpty()) return true;
        String url = live.get().getUrl();
        webhooks.decideBy(url);
        if (!webhooks.recognizes(url)) {
            log.warn(
                    "outline.webhook: left subscription {} of workspaceId={} alone: reason=otherPublicAddress",
                    subscriptionId,
                    grant.workspaceId());
            reportOtherAddress(grant, false);
            return false;
        }
        reportOtherAddress(grant, true);
        return Boolean.FALSE.equals(live.get().getEnabled())
                || route == null
                || !credential.isCurrent(route)
                || !OutlineDeliveryUrl.of(publicApiUrls, route).value().equals(url);
    }

    private void reportOtherAddress(Grant grant, boolean recovered) {
        attention.reportUnlessOther(
                grant.connectionId(), grant.workspaceId(), Problem.WEBHOOK_AT_OTHER_ADDRESS, recovered);
    }

    /**
     * Registers a subscription on a new route and stores it in place of the one in {@code read}; {@code false} when
     * Outline did not register one.
     */
    private boolean register(Grant grant, String token, HookSet read) {
        long workspaceId = grant.workspaceId();
        // Deliveries land on the receiver's route endpoint, are verified against the route's derived secret, and are
        // stored in the provider event inbox (ADR 0023 §3).
        OutlineRouteCredential.Issued route = credential.issue();
        String deliveryUrl = OutlineDeliveryUrl.of(publicApiUrls, route.route()).value();
        UUID hook = UUID.randomUUID();
        UUID registration;
        try {
            registration = subscriptions.begin(grant, read, hook, deliveryUrl);
        } catch (ObjectOptimisticLockingFailureException changed) {
            log.warn("outline.webhook: connection of workspaceId={} changed before the registration", workspaceId);
            return false;
        }
        try {
            String subscriptionId = grant.call(
                    access,
                    () -> outlineApiClient.createWebhookSubscription(
                            grant.serverUrl(),
                            token,
                            SUBSCRIPTION_NAME + " [" + hook + "]",
                            deliveryUrl,
                            route.signingSecret(),
                            OutlineWebhookEvents.SUBSCRIBED_EVENTS));
            if (subscriptionId == null || subscriptionId.isBlank()) {
                log.warn("outline.webhook: register returned no subscription id for workspaceId={}", workspaceId);
                return false;
            }
            boolean stored = subscriptions.complete(
                    grant,
                    registration,
                    new StoredOutlineSubscriptions.Created(hook, subscriptionId, deliveryUrl, route.route()));
            if (!stored) {
                // The connection or key changed meanwhile: nothing holds this subscription, so it must not stay
                // upstream.
                log.warn(
                        "outline.webhook: connection of workspaceId={} changed; deleting the new subscription",
                        workspaceId);
                return false;
            }
            log.info("outline.webhook: registered subscription {} for workspaceId={}", subscriptionId, workspaceId);
            reportOtherAddress(grant, true);
            return true;
        } catch (RuntimeException e) {
            // Best-effort: the periodic reconcile still keeps the mirror fresh without a subscription.
            log.warn(
                    "outline.webhook: registration failed for workspaceId={}: {}",
                    workspaceId,
                    e.getClass().getSimpleName());
            if (createdNothing(e)) {
                // An instance admin must not be asked to look for a subscription that Outline never made.
                subscriptions.abandon(grant, registration);
            }
            return false;
        }
    }

    /**
     * Whether the request was never sent, or Outline refused it: its API answers with these statuses before it stores a
     * subscription. After any other failure, such as a timeout answer, a subscription can exist.
     */
    private static boolean createdNothing(RuntimeException failure) {
        return failure instanceof OutlineAccess.ChangedException
                || (failure instanceof OutlineApiException
                        && failure.getCause() instanceof WebClientResponseException answer
                        && REFUSALS.contains(answer.getStatusCode().value()));
    }
}

package de.tum.cit.aet.hephaestus.connections.provider.outline.webhook;

import de.tum.cit.aet.hephaestus.accounts.identity.spi.IntegrationKind;
import de.tum.cit.aet.hephaestus.connections.connection.ConnectionLifecycleEvent;
import de.tum.cit.aet.hephaestus.connections.connection.ConnectionProblemRecorder;
import de.tum.cit.aet.hephaestus.connections.connection.ConnectionProblemType;
import de.tum.cit.aet.hephaestus.connections.connection.ConnectionQueries;
import de.tum.cit.aet.hephaestus.connections.connection.ConnectionState;
import de.tum.cit.aet.hephaestus.connections.connection.ConnectionWebhookQueries;
import de.tum.cit.aet.hephaestus.connections.provider.CredentialBundle.BearerToken;
import de.tum.cit.aet.hephaestus.connections.provider.ProviderReply;
import de.tum.cit.aet.hephaestus.connections.provider.WebhookSet;
import de.tum.cit.aet.hephaestus.connections.provider.outline.OutlineAccess;
import de.tum.cit.aet.hephaestus.connections.provider.outline.OutlineAccess.Grant;
import de.tum.cit.aet.hephaestus.connections.provider.outline.OutlineApiException;
import de.tum.cit.aet.hephaestus.connections.provider.outline.client.OutlineKeys;
import de.tum.cit.aet.hephaestus.connections.provider.outline.client.model.OutlineWebhookSubscription;
import de.tum.cit.aet.hephaestus.platform.egress.InstanceWebhooks;
import de.tum.cit.aet.hephaestus.platform.errors.PublicAddressNotConfirmedException;
import de.tum.cit.aet.hephaestus.platform.locks.ClusterLock;
import de.tum.cit.aet.hephaestus.platform.tenancy.WorkspaceAgnostic;
import de.tum.cit.aet.hephaestus.platform.web.PublicApiUrls;
import java.time.Duration;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import net.javacrumbs.shedlock.spring.annotation.SchedulerLock;
import org.jspecify.annotations.Nullable;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.orm.ObjectOptimisticLockingFailureException;
import org.springframework.scheduling.annotation.Async;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;
import org.springframework.transaction.event.TransactionPhase;
import org.springframework.transaction.event.TransactionalEventListener;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import org.springframework.util.Assert;
import org.springframework.web.reactive.function.client.WebClientResponseException;

/**
 * Registers and replaces a workspace's Outline webhook subscription: when the connection starts, every
 * 5 minutes if none is stored on a current route, and every 6 hours by reading the stored one back, because Outline
 * disables a subscription after repeated delivery failures. Each registration gets a new route ({@link OutlineWebhookSigningSecret}); the subscription id and
 * the route are stored as the connection's webhook, and the signing secret is derived from the route, never stored.
 *
 * <p>Best-effort and never throws: without a routing key or token, or on any Outline-side failure, the
 * periodic reconcile remains the source of truth and a missing subscription only costs freshness.
 *
 * <p>The single seam through which a subscription id changes. The receiver reads the id from the connection when a
 * delivery arrives, so a stored id takes effect with the delivery after its commit.
 */
@Component
@ConditionalOnProperty(name = "hephaestus.integration.outline.enabled", havingValue = "true", matchIfMissing = false)
public class OutlineWebhookSubscriptionRegistrar {

    private static final Logger log = LoggerFactory.getLogger(OutlineWebhookSubscriptionRegistrar.class);

    /** Subscription display name in the owner's Outline settings. */
    private static final String SUBSCRIPTION_NAME = "Hephaestus documentation sync";

    /** Invalid request, unknown key, missing permission and unknown resource. A limit has its own exception. */
    private static final Set<Integer> REFUSALS = Set.of(400, 401, 403, 404);

    private final OutlineAccess access;
    private final OutlineKeys keys;
    private final StoredOutlineWebhookSubscriptions webhookSubscriptions;
    private final OutlineWebhookClient outlineApiClient;
    private final OutlineWebhookSigningSecret secret;
    private final PublicApiUrls publicApiUrls;
    private final InstanceWebhooks webhooks;

    private final ConnectionQueries connections;

    private final ConnectionWebhookQueries hooks;

    private final ConnectionProblemRecorder recorder;

    private final ClusterLock locks;

    /** How long a registration waits for another of the same workspace; one that waits longer is left to the heal. */
    private static final Duration REGISTRATION_WAIT = Duration.ofMinutes(1);

    public OutlineWebhookSubscriptionRegistrar(
            OutlineAccess access,
            OutlineKeys keys,
            StoredOutlineWebhookSubscriptions webhookSubscriptions,
            OutlineWebhookClient outlineApiClient,
            OutlineWebhookSigningSecret secret,
            PublicApiUrls publicApiUrls,
            InstanceWebhooks webhooks,
            ConnectionQueries connections,
            ConnectionWebhookQueries hooks,
            ConnectionProblemRecorder recorder,
            ClusterLock locks) {
        this.access = access;
        this.keys = keys;
        this.webhookSubscriptions = webhookSubscriptions;
        this.outlineApiClient = outlineApiClient;
        this.secret = secret;
        this.publicApiUrls = publicApiUrls;
        this.webhooks = webhooks;
        this.connections = connections;
        this.hooks = hooks;
        this.recorder = recorder;
        this.locks = locks;
    }

    @Async
    @TransactionalEventListener(phase = TransactionPhase.AFTER_COMMIT)
    public void onActivated(ConnectionLifecycleEvent.Activated event) {
        if (event.kind() != IntegrationKind.OUTLINE) return;
        try {
            ensureSubscription(event.workspaceId());
        } catch (RuntimeException e) {
            // Nobody waits for this thread. The heal registers what is missing.
            log.warn(
                    "outline.webhook: registration at the start failed for workspaceId={}: {}",
                    event.workspaceId(),
                    e.getClass().getSimpleName());
        }
    }

    /**
     * Registers the subscription of every ACTIVE connection that has none on a current route: after an upgrade, a
     * routing key rotation, or a registration that failed. Runs at start and every 5 minutes. It cannot register while
     * the workspace is not active.
     *
     * <p>While no public address is stored, it also reads the subscriptions on a current route, because the first one
     * that Outline reports decides the address ({@link InstanceWebhooks}).
     */
    @Scheduled(fixedDelayString = "PT5M", initialDelayString = "PT30S")
    @SchedulerLock(name = "outline-webhook-heal", lockAtMostFor = "PT15M", lockAtLeastFor = "PT1M")
    @WorkspaceAgnostic(
            "Heals the Outline subscription of every workspace; each registration is scoped to its workspace")
    public void healRoutes() {
        if (!secret.isConfigured()) {
            return;
        }
        for (long workspaceId :
                connections.findWorkspaceIdsByKindAndState(IntegrationKind.OUTLINE, ConnectionState.ACTIVE)) {
            try {
                if (!hasCurrentRoute(workspaceId) || webhooks.isUndecided()) {
                    ensureSubscription(workspaceId);
                }
            } catch (RuntimeException e) {
                log.warn(
                        "outline.webhook: heal failed for workspaceId={}: {}",
                        workspaceId,
                        e.getClass().getSimpleName());
            }
        }
    }

    /**
     * Reads every stored subscription back, so one that was deleted or disabled at Outline is replaced within 6 hours.
     * {@link #healRoutes()} asks Outline nothing about a subscription on a current route.
     */
    @Scheduled(fixedDelayString = "PT6H", initialDelayString = "PT5M")
    @SchedulerLock(name = "outline-webhook-check", lockAtMostFor = "PT1H", lockAtLeastFor = "PT1M")
    @WorkspaceAgnostic("Checks the Outline subscription of every workspace; each check is scoped to its workspace")
    public void checkSubscriptions() {
        for (long workspaceId :
                connections.findWorkspaceIdsByKindAndState(IntegrationKind.OUTLINE, ConnectionState.ACTIVE)) {
            try {
                ensureSubscription(workspaceId);
            } catch (RuntimeException e) {
                log.warn(
                        "outline.webhook: check failed for workspaceId={}: {}",
                        workspaceId,
                        e.getClass().getSimpleName());
            }
        }
    }

    private boolean hasCurrentRoute(long workspaceId) {
        return connections
                .findActive(workspaceId, IntegrationKind.OUTLINE)
                .map(connection -> hooks.find(workspaceId, connection.id()).route())
                .filter(secret::isCurrent)
                .isPresent();
    }

    /**
     * Ensures the workspace has a live webhook subscription. Without a stored id this
     * registers one (a quiet no-op when the integration has no routing key, no single usable Outline
     * connection, or no token). With a stored id it first reads the subscription upstream: gone,
     * {@code enabled=false} (Outline disables a subscription whose deliveries fail too often), posting to
     * another URL of this server, or on a route of a retired routing key is replaced: a new one is registered, and the
     * old one is marked for removal as the new one is stored. A failed registration keeps the old one. An unverifiable
     * upstream (listing failed) changes nothing. Neither does a subscription that posts to another public address: a
     * restored copy of the database holds the subscription, and the token, of the installation that it was copied from.
     * After an instance admin confirmed a move to this address, such a subscription is replaced.
     *
     * <p>Serialized per workspace on every server ({@link ClusterLock}): the activation listener and both
     * schedules can reach the same route-less workspace at once, on one server or on two, and two registrations would leave
     * the loser's subscription upstream. A call that cannot take the lock leaves the workspace to the next heal.
     */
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
        if (!secret.isConfigured()) {
            return;
        }
        Grant grant = access.findActive(workspaceId).orElse(null);
        String token =
                grant == null ? null : keys.keyOf(grant).map(BearerToken::token).orElse(null);
        if (grant == null || token == null) {
            return;
        }
        WebhookSet stored = webhookSubscriptions.find(grant).orElse(null);
        if (stored == null) {
            return;
        }

        if (stored.single().isPresent()) {
            String storedId = stored.single().get().nativeId();
            if (!isReplaceable(grant, token, storedId, stored.route())) return;
            if (access.current(grant).isEmpty()) {
                // The connection or key changed. The heal checks the current one, but it skips a stored route that is
                // current: the check every 6 hours reads that one.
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
                || !secret.isCurrent(route)
                || !OutlineWebhookUrl.of(publicApiUrls, route).value().equals(url);
    }

    private void reportOtherAddress(Grant grant, boolean recovered) {
        recorder.report(
                grant.connectionId(), grant.workspaceId(), ConnectionProblemType.WEBHOOK_AT_OTHER_ADDRESS, recovered);
    }

    /**
     * Registers a subscription on a new route and stores it in place of the one in {@code read}; {@code false} when
     * Outline did not register one.
     */
    private boolean register(Grant grant, String token, WebhookSet read) {
        long workspaceId = grant.workspaceId();
        // Deliveries land on the receiver's route endpoint, are verified against the route's derived secret, and are
        // stored in the provider event inbox (ADR 0023 §3).
        OutlineWebhookSigningSecret.Issued route = secret.issue();
        String deliveryUrl = OutlineWebhookUrl.of(publicApiUrls, route.route()).value();
        UUID hook = UUID.randomUUID();
        UUID registration;
        try {
            registration = webhookSubscriptions.begin(grant, read, hook, deliveryUrl);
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
            boolean stored = webhookSubscriptions.complete(
                    grant,
                    registration,
                    new StoredOutlineWebhookSubscriptions.Created(hook, subscriptionId, deliveryUrl, route.route()));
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
            // Best-effort: the scheduled sync still keeps the mirror fresh without a subscription.
            log.warn(
                    "outline.webhook: registration failed for workspaceId={}: {}",
                    workspaceId,
                    e.getClass().getSimpleName());
            if (createdNothing(e)) {
                // An instance admin must not be asked to look for a subscription that Outline never made.
                webhookSubscriptions.abandon(grant, registration);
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
                || failure instanceof ProviderReply.ThrottleException
                || (failure instanceof OutlineApiException
                        && failure.getCause() instanceof WebClientResponseException answer
                        && REFUSALS.contains(answer.getStatusCode().value()));
    }
}

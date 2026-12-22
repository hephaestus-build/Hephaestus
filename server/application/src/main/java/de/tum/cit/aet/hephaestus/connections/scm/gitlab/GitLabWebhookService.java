package de.tum.cit.aet.hephaestus.connections.scm.gitlab;

import de.tum.cit.aet.hephaestus.accounts.identity.spi.IntegrationKind;
import de.tum.cit.aet.hephaestus.connections.api.HookSet;
import de.tum.cit.aet.hephaestus.connections.api.HookSet.Hook;
import de.tum.cit.aet.hephaestus.connections.api.IntegrationAttention;
import de.tum.cit.aet.hephaestus.connections.api.IntegrationAttentionChangedEvent.Problem;
import de.tum.cit.aet.hephaestus.connections.connection.Connection;
import de.tum.cit.aet.hephaestus.connections.connection.ConnectionConfig.WebhookFailure;
import de.tum.cit.aet.hephaestus.connections.connection.ConnectionService;
import de.tum.cit.aet.hephaestus.connections.connection.ConnectionSettings;
import de.tum.cit.aet.hephaestus.connections.provider.ProviderResourceAdapter;
import de.tum.cit.aet.hephaestus.connections.repair.ProviderResourceRegistrations;
import de.tum.cit.aet.hephaestus.connections.scm.gitlab.GitLabHookAddresses.Draft;
import de.tum.cit.aet.hephaestus.connections.scm.gitlab.GitLabHookAddresses.HookState;
import de.tum.cit.aet.hephaestus.connections.scm.gitlab.GitLabWebhookClient.Delivery;
import de.tum.cit.aet.hephaestus.connections.scm.gitlab.GitLabWebhookClient.HookParent;
import de.tum.cit.aet.hephaestus.connections.scm.gitlab.GitLabWebhookClient.WebhookInfo;
import de.tum.cit.aet.hephaestus.connections.scm.gitlab.connect.GitLabConfig;
import de.tum.cit.aet.hephaestus.connections.scm.gitlab.metrics.GitLabConnectionMetrics;
import de.tum.cit.aet.hephaestus.platform.errors.PublicAddressNotConfirmedException;
import de.tum.cit.aet.hephaestus.platform.security.ScmOrigin;
import de.tum.cit.aet.hephaestus.workspaces.spi.WorkspaceProviderAccounts;
import de.tum.cit.aet.hephaestus.workspaces.spi.WorkspaceProviderAccounts.SourceAccount;
import io.micrometer.core.instrument.Counter;
import io.micrometer.core.instrument.MeterRegistry;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Objects;
import java.util.Optional;
import java.util.UUID;
import net.javacrumbs.shedlock.core.LockConfiguration;
import net.javacrumbs.shedlock.core.LockProvider;
import net.javacrumbs.shedlock.core.SimpleLock;
import net.javacrumbs.shedlock.spring.annotation.SchedulerLock;
import org.jspecify.annotations.Nullable;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.orm.ObjectOptimisticLockingFailureException;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Service;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import org.springframework.util.Assert;
import org.springframework.web.reactive.function.client.WebClientResponseException;

/**
 * Registers and checks group hooks. When GitLab refuses a group hook, each monitored project gets its own hook.
 * The clients are optional because a deployment can disable GitLab.
 */
@Service
public class GitLabWebhookService implements GitLabSyncSetup {

    private static final Logger log = LoggerFactory.getLogger(GitLabWebhookService.class);
    /** Covers one reconcile of every project of a large group, each with a few 15-second provider calls. */
    private static final Duration RECONCILE_AT_MOST = Duration.ofMinutes(30);

    private final ObjectProvider<GitLabWebhookClient> webhookClientProvider;
    private final GitLabHookAddresses addresses;
    private final GitLabHookCreation creation;
    private final GitLabProjectHooks projectHooks;
    private final WorkspaceProviderAccounts accounts;
    private final ConnectionService connectionService;
    private final ConnectionSettings settings;
    private final ProviderResourceRegistrations registrations;
    private final ObjectProvider<GitLabTokenLifecycleService> tokenLifecycle;
    private final IntegrationAttention attention;
    private final ObjectProvider<LockProvider> locks;
    private final Counter deliveryFailures;

    public GitLabWebhookService(
            ObjectProvider<GitLabWebhookClient> webhookClientProvider,
            GitLabHookAddresses addresses,
            GitLabHookCreation creation,
            GitLabProjectHooks projectHooks,
            WorkspaceProviderAccounts accounts,
            ConnectionService connectionService,
            ConnectionSettings settings,
            ProviderResourceRegistrations registrations,
            ObjectProvider<GitLabTokenLifecycleService> tokenLifecycle,
            IntegrationAttention attention,
            ObjectProvider<LockProvider> locks,
            MeterRegistry meters) {
        this.webhookClientProvider = webhookClientProvider;
        this.addresses = addresses;
        this.creation = creation;
        this.projectHooks = projectHooks;
        this.accounts = accounts;
        this.connectionService = connectionService;
        this.settings = settings;
        this.registrations = registrations;
        this.tokenLifecycle = tokenLifecycle;
        this.attention = attention;
        this.locks = locks;
        deliveryFailures = Counter.builder(GitLabConnectionMetrics.WEBHOOK_DELIVERY_FAILURES)
                .description("GitLab connection checks that found a failed webhook delivery")
                .register(meters);
    }

    @Override
    public void rotateTokenIfNeeded(long workspaceId) {
        var lifecycle = tokenLifecycle.getIfAvailable();
        if (lifecycle != null) lifecycle.check(workspaceId);
    }

    @Override
    public boolean isRegistrationEnabled() {
        return addresses.isConfigured() && webhookClientProvider.getIfAvailable() != null && creation.isAllowed();
    }

    @Override
    public HookWork beforeSync(long workspaceId) {
        if (!isRegistrationEnabled()) return HookWork.NONE;
        var registration = activeRegistration(workspaceId);
        if (registration == null) return HookWork.NONE;
        if (!registration.hooks().projectHooks().isEmpty()) return HookWork.RECONCILE_PROJECTS;
        return registration.hooks().hooks().isEmpty() && registration.config().webhooksRefusedAt() == null
                ? HookWork.INITIALIZE
                : HookWork.NONE;
    }

    /**
     * Registers the connection's own hooks for the current routing key, idempotently.
     *
     * <p>Each hook gets its identity before GitLab creates it. Its URL names the connection, the key and the signed
     * route, and its token is the deterministic {@link GitLabRouteCredential} for that route, so a stored hook can be
     * compared with what GitLab reports. A hook is never edited: the stored one is kept, or a new hook replaces it. The
     * new one is stored only if the connection is still the one this registration started from, so a slower
     * registration under an older key cannot replace a newer hook. The transaction that stores it also captures the
     * removal of the replaced hook, so a failed registration keeps the old one. A stored hook of an unknown key is left
     * alone.
     *
     * <p>While a stored hook posts to another public address, nothing is registered or released: a restored copy of the
     * database holds the hooks, and the token, of the installation that it was copied from. After an instance admin
     * confirmed a move to this address, such a hook is this installation's, and a new one replaces it.
     *
     * <p>While no address is stored, a hook that GitLab reports decides which one the database belongs to
     * ({@link InstallationWebhooks}). Until then nothing is sent.
     *
     * @param workspace the workspace to register a webhook for
     * @return result indicating success or failure with reason
     */
    @Override
    public WebhookSetupResult registerWebhook(SourceAccount workspace) {
        return registerWebhook(workspace, false);
    }

    /**
     * {@link #registerWebhook(SourceAccount)}. With {@code verify}, it also reads each stored project hook back and
     * replaces one that GitLab deleted or disabled.
     */
    private WebhookSetupResult registerWebhook(SourceAccount workspace, boolean verify) {
        Assert.state(
                !TransactionSynchronizationManager.isActualTransactionActive(),
                "Provider calls require no active transaction");
        Long connectionId = connectionService
                .findActive(workspace.id(), IntegrationKind.GITLAB)
                .map(Connection::getId)
                .orElse(null);
        if (connectionId == null) {
            return WebhookSetupResult.skipped(WebhookSetupResult.Reason.NOT_GITLAB);
        }
        LockProvider provider = locks.getIfAvailable();
        if (provider == null) {
            return WebhookSetupResult.skipped(WebhookSetupResult.Reason.CLIENT_UNAVAILABLE);
        }
        // Initialization, each sync and the health check reconcile the same hooks. Each reads the stored hooks and
        // then writes them back, so two at once could drop a hook the other recorded and leave it at GitLab.
        Optional<SimpleLock> lock = provider.lock(new LockConfiguration(
                Instant.now(), "gitlab-webhook-" + connectionId, RECONCILE_AT_MOST, Duration.ZERO));
        if (lock.isEmpty()) {
            return WebhookSetupResult.skipped(WebhookSetupResult.Reason.IN_PROGRESS);
        }
        try {
            return reconcile(workspace, verify);
        } finally {
            lock.get().unlock();
        }
    }

    private WebhookSetupResult reconcile(SourceAccount workspace, boolean verify) {
        // The generations come first, so they are never newer than the settings that this reconcile acts on.
        Optional<Connection> connection = connectionService.findActive(workspace.id(), IntegrationKind.GITLAB);
        Optional<GitLabConfig> configOpt = connectionService
                .findActiveConfig(workspace.id(), IntegrationKind.GITLAB)
                .map(GitLabConfig.class::cast);
        if (configOpt.isEmpty() || connection.isEmpty()) {
            return WebhookSetupResult.skipped(WebhookSetupResult.Reason.NOT_GITLAB);
        }

        if (!addresses.isConfigured()) {
            return WebhookSetupResult.skipped(WebhookSetupResult.Reason.ROUTING_SECRET_MISSING);
        }

        var client = webhookClientProvider.getIfAvailable();
        if (client == null) {
            return WebhookSetupResult.skipped(WebhookSetupResult.Reason.CLIENT_UNAVAILABLE);
        }

        Long scopeId = workspace.id();
        String accountLogin = workspace.accountLogin();
        if (accountLogin == null || accountLogin.isBlank()) {
            return WebhookSetupResult.skipped(WebhookSetupResult.Reason.GROUP_PATH_MISSING);
        }
        GitLabConfig config = configOpt.get();
        Optional<String> origin = ScmOrigin.of(config.serverUrl());
        Long connectionId = connection.get().getId();
        if (origin.isEmpty() || connectionId == null) {
            return WebhookSetupResult.skipped(WebhookSetupResult.Reason.CONNECTION_NOT_CONFIGURED);
        }
        HookSet stored = registrations.hooks(scopeId, connectionId);

        try {
            long groupId = config.gitlabGroupId();
            var target = new GitLabHookTarget(
                    scopeId,
                    connectionId,
                    connection.get().getLifecycleGeneration(),
                    connection.get().getCredentialsGeneration(),
                    origin.get(),
                    groupId,
                    accountLogin);

            // A stored group hook that still exists stays in use, whatever the listing answers. A connection on
            // project hooks stays on them: the tier that refused group hooks still refuses them.
            Hook groupHook = stored.single().orElse(null);
            Optional<WebhookInfo> live = groupHook == null
                    ? Optional.empty()
                    : client.getGroupWebhook(scopeId, groupId, Long.parseLong(groupHook.nativeId()));
            Optional<Integer> groupRefusal = !stored.projectHooks().isEmpty()
                    ? Optional.of(0)
                    : live.isPresent() ? Optional.empty() : groupHookRefusal(client, scopeId, groupId);
            if (groupRefusal.isPresent()) {
                // A stored URL does not show that somebody changed the hook, so a shown problem is checked at GitLab.
                boolean verifyAll = verify
                        || config.webhooksRefusedAt() != null
                        || connection.get().getAttentionProblem() == Problem.WEBHOOK_AT_OTHER_ADDRESS;
                WebhookSetupResult result =
                        projectHooks.reconcile(client, target, stored, verifyAll, groupRefusal.get());
                reportAvailability(connection.get(), config, groupHook != null, scopeId, result);
                return result;
            }

            // A group hook registered by a 1.0 release candidate records no ownership. If it posts to exactly the route
            // that a release candidate gave this connection, the URL that GitLab reports is its ownership. At any other
            // URL it stays unowned, because someone may have changed it. Remove this with the rc-to-1.0 cutover code
            // (#4559).
            if (groupHook != null
                    && live.isPresent()
                    && groupHook.ownershipHash() == null
                    && addresses.isReleaseCandidateHook(
                            target, stored, groupHook, live.get().url())) {
                String recorded = ProviderResourceAdapter.fingerprint(live.get().url());
                if (!registrations.recordOwnership(
                        scopeId, connectionId, connection.get().getVersion(), groupHook.id(), recorded)) {
                    return WebhookSetupResult.skipped(WebhookSetupResult.Reason.SUPERSEDED);
                }
                stored = stored.withOwnership(groupHook.id(), recorded);
                groupHook = stored.single().orElseThrow();
                log.info(
                        "Recorded the ownership of a webhook: workspaceId={}, webhookId={}",
                        scopeId,
                        groupHook.nativeId());
            }

            if (groupHook != null) {
                HookState state = addresses.state(target, stored, groupHook, live);
                Optional<WebhookSetupResult> left = state.leftAlone();
                if (left.isPresent()) {
                    reportAvailability(connection.get(), config, true, scopeId, left.get());
                    return left.get();
                }
                if (state == HookState.CURRENT) {
                    log.debug(
                            "Webhook already registered: workspaceId={}, webhookId={}", scopeId, groupHook.nativeId());
                    var result = WebhookSetupResult.success(Long.parseLong(groupHook.nativeId()), groupId);
                    reportAvailability(connection.get(), config, true, scopeId, result);
                    return result;
                }
            }

            Draft draft = addresses.draft(target, UUID.randomUUID(), null);
            UUID repair = creation.begin(target, stored, draft);
            Hook created = creation.create(
                    target,
                    repair,
                    draft,
                    hook -> client.registerGroupWebhook(scopeId, groupId, hook),
                    () -> client.listGroupWebhooks(scopeId, groupId));

            // The replaced hook is retired here, with the adoption. A superseded creation is captured for removal.
            if (!registrations.completeRegistration(
                    scopeId,
                    connectionId,
                    repair,
                    GitLabHookCreation.resource(target, created),
                    ignored -> HookSet.group(draft.registration(), created))) {
                log.info("Webhook registration superseded by a concurrent one: workspaceId={}", scopeId);
                return WebhookSetupResult.skipped(WebhookSetupResult.Reason.SUPERSEDED);
            }

            long webhookId = Long.parseLong(created.nativeId());
            log.info("Registered webhook: workspaceId={}, groupId={}, webhookId={}", scopeId, groupId, webhookId);
            var result = WebhookSetupResult.success(webhookId, groupId);
            reportAvailability(connection.get(), config, true, scopeId, result);
            return result;
        } catch (ObjectOptimisticLockingFailureException changed) {
            return WebhookSetupResult.skipped(WebhookSetupResult.Reason.SUPERSEDED);
        } catch (PublicAddressNotConfirmedException stopped) {
            // The stored hooks stay as they are, and the connection has no problem of its own.
            return WebhookSetupResult.skipped(WebhookSetupResult.Reason.PUBLIC_ADDRESS_NOT_CONFIRMED);
        } catch (WebClientResponseException e) {
            int status = e.getStatusCode().value();
            // A provider error response can echo the webhook secret or private request data.
            log.atWarn()
                    .addKeyValue("event.name", "integration.webhook.registration.failed")
                    .addKeyValue("integration.kind", IntegrationKind.GITLAB)
                    .addKeyValue("workspace.id", scopeId)
                    .addKeyValue("http.response.status_code", status)
                    .log("GitLab webhook registration failed");
            return WebhookSetupResult.failed(
                    GitLabWebhookClient.isPermissionOrNotFoundError(e.getStatusCode())
                            ? WebhookSetupResult.Reason.PERMISSION_DENIED
                            : WebhookSetupResult.Reason.API_ERROR,
                    status);
        }
    }

    /**
     * The status with which GitLab refused group hooks, or empty when it lists them. Community Edition has no group
     * hook API (404), and an unlicensed instance or a token without the Owner role is refused (403). Project hooks need
     * only the Maintainer role, in every tier.
     */
    private static Optional<Integer> groupHookRefusal(GitLabWebhookClient client, Long scopeId, long groupId) {
        try {
            client.listGroupWebhooks(scopeId, groupId);
            return Optional.empty();
        } catch (WebClientResponseException e) {
            int status = e.getStatusCode().value();
            if (status == 403 || status == 404) return Optional.of(status);
            throw e;
        }
    }

    /**
     * Records whether GitLab delivers to this connection. Only a refusal of every hook raises the problem, so a
     * transient error never claims that GitLab cannot deliver.
     */
    private void reportAvailability(
            Connection connection, GitLabConfig config, boolean groupHook, Long scopeId, WebhookSetupResult result) {
        // A registered hook clears the record as it is stored. The record, not the notice, stops each sync from
        // running the setup again: another problem can hold the notice.
        if (result.reason() == WebhookSetupResult.Reason.HOOKS_REFUSED && config.webhooksRefusedAt() == null) {
            settings.update(
                    scopeId, IntegrationKind.GITLAB, cfg -> ((GitLabConfig) cfg).withWebhooksRefusedAt(Instant.now()));
        }
        // The connection read before the provider calls only spares a write; the attention service decides under lock.
        Problem shown = connection.getAttentionProblem();
        long connectionId = Objects.requireNonNull(connection.getId());
        // A group hook that project hooks could not replace is one that GitLab does not show, so it proves nothing.
        boolean delivers = result.registered()
                || (result.reason() == WebhookSetupResult.Reason.PROJECT_HOOKS_INCOMPLETE && !groupHook);
        Problem found = switch (result.reason()) {
            case HOOKS_REFUSED -> Problem.WEBHOOK_UNAVAILABLE;
            case OTHER_PUBLIC_ADDRESS -> Problem.WEBHOOK_AT_OTHER_ADDRESS;
            case null, default -> null;
        };
        // GitLab refuses every hook only after no stored hook showed another address, so one problem ends the other.
        if ((shown == Problem.WEBHOOK_UNAVAILABLE || shown == Problem.WEBHOOK_AT_OTHER_ADDRESS)
                && (delivers || (found != null && found != shown))) {
            attention.reportUnlessOther(connectionId, scopeId, shown, true);
            shown = null;
        }
        if (found != null && shown == null) attention.reportUnlessOther(connectionId, scopeId, found, false);
    }

    private record Registration(long connectionId, GitLabConfig config, HookSet hooks) {}

    private @Nullable Registration activeRegistration(long workspaceId) {
        var connection = connectionService
                .findActive(workspaceId, IntegrationKind.GITLAB)
                .orElse(null);
        Long id = connection == null ? null : connection.getId();
        if (connection == null || id == null || !(connection.getConfig() instanceof GitLabConfig config)) return null;
        return new Registration(id, config, registrations.hooks(workspaceId, id));
    }

    private void checkDeliveries(GitLabWebhookClient client, long workspaceId, long connectionId) {
        var registration = activeRegistration(workspaceId);
        if (registration == null || registration.connectionId() != connectionId) return;
        var config = registration.config();

        List<Delivery> observations = registration.hooks().hooks().stream()
                .map(hook -> {
                    long nativeId = Long.parseLong(hook.nativeId());
                    return hook.projectId() == null
                            ? client.latestDelivery(workspaceId, HookParent.GROUP, config.gitlabGroupId(), nativeId)
                            : client.latestDelivery(workspaceId, HookParent.PROJECT, hook.projectId(), nativeId);
                })
                .toList();
        if (observations.isEmpty()) return;
        WebhookFailure failure;
        if (observations.contains(Delivery.CONNECTION_ERROR)) failure = WebhookFailure.CONNECTION_ERROR;
        else if (observations.contains(Delivery.HTTP_ERROR)) failure = WebhookFailure.HTTP_ERROR;
        else if (observations.contains(Delivery.UNKNOWN)) return;
        else failure = null;

        if (failure != null) {
            deliveryFailures.increment();
            log.atWarn()
                    .addKeyValue("event.name", "integration.webhook.delivery.failed")
                    .addKeyValue("workspace.id", workspaceId)
                    .addKeyValue("reason", failure)
                    .log("GitLab reported a failed webhook delivery");
        }
        if (failure != config.webhookFailure()) {
            // The provider read runs outside the lifecycle lock. Discard it if the registration changed.
            settings.update(
                    workspaceId,
                    IntegrationKind.GITLAB,
                    current -> config.equals(current)
                                    && registration.hooks().equals(registrations.hooks(workspaceId, connectionId))
                            ? config.withWebhookFailure(failure)
                            : current);
        }
    }

    /**
     * Periodic health check for GitLab webhooks.
     * <p>
     * GitLab auto-disables webhooks after 40 consecutive failures. This scheduled
     * method reads back every stored hook and replaces one that was deleted or disabled externally, or that an
     * earlier version registered without its own identity. A refused connection asks GitLab again.
     * <p>
     * Runs two minutes after start, because the receiver refuses the deliveries of a hook without its own identity,
     * and then every 6 hours. Non-fatal: errors are logged but don't affect other operations.
     */
    @Scheduled(initialDelayString = "PT2M", fixedDelayString = "PT6H")
    @SchedulerLock(name = "gitlab-webhook-health", lockAtMostFor = "PT30M", lockAtLeastFor = "PT5M")
    public void checkWebhookHealth() {
        var client = webhookClientProvider.getIfAvailable();
        if (client == null || !addresses.isConfigured()) {
            return;
        }

        for (SourceAccount workspace : accounts.activeSourceAccounts()) {
            long workspaceId = workspace.id();
            try {
                var registration = activeRegistration(workspaceId);
                if (registration == null
                        || (registration.hooks().hooks().isEmpty()
                                && registration.config().webhooksRefusedAt() == null)) continue;
                WebhookSetupResult result = registerWebhook(workspace, true);
                if (result.registered() || result.reason() == WebhookSetupResult.Reason.PROJECT_HOOKS_INCOMPLETE) {
                    checkDeliveries(client, workspaceId, registration.connectionId());
                }
                if (!result.registered()) {
                    log.warn("GitLab webhook health check: workspaceId={}, reason={}", workspaceId, result.reason());
                }
            } catch (Exception e) {
                log.debug("Webhook health check failed: workspaceId={}", workspaceId, e);
            }
        }
    }
}

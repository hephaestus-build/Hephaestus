package de.tum.cit.aet.hephaestus.connections.provider.gitlab.webhook;

import de.tum.cit.aet.hephaestus.accounts.identity.spi.IntegrationKind;
import de.tum.cit.aet.hephaestus.connections.connection.Connection;
import de.tum.cit.aet.hephaestus.connections.connection.ConnectionProblemService;
import de.tum.cit.aet.hephaestus.connections.connection.ConnectionProblemType;
import de.tum.cit.aet.hephaestus.connections.connection.ConnectionService;
import de.tum.cit.aet.hephaestus.connections.connection.ProviderResourceRegistrations;
import de.tum.cit.aet.hephaestus.connections.provider.ProviderReply;
import de.tum.cit.aet.hephaestus.connections.provider.ProviderResourceAdapter;
import de.tum.cit.aet.hephaestus.connections.provider.WebhookSet;
import de.tum.cit.aet.hephaestus.connections.provider.WebhookSet.Hook;
import de.tum.cit.aet.hephaestus.connections.provider.gitlab.GitLabSyncSetup;
import de.tum.cit.aet.hephaestus.connections.provider.gitlab.GitLabWebhookRegistrationResult;
import de.tum.cit.aet.hephaestus.connections.provider.gitlab.client.GitLabConnectionMetricNames;
import de.tum.cit.aet.hephaestus.connections.provider.gitlab.connection.GitLabConfig;
import de.tum.cit.aet.hephaestus.connections.provider.gitlab.credential.GitLabTokenLifecycleService;
import de.tum.cit.aet.hephaestus.connections.provider.gitlab.webhook.GitLabWebhookAddresses.Draft;
import de.tum.cit.aet.hephaestus.connections.provider.gitlab.webhook.GitLabWebhookAddresses.HookState;
import de.tum.cit.aet.hephaestus.connections.provider.gitlab.webhook.GitLabWebhookClient.Delivery;
import de.tum.cit.aet.hephaestus.connections.provider.gitlab.webhook.GitLabWebhookClient.HookParent;
import de.tum.cit.aet.hephaestus.connections.provider.gitlab.webhook.GitLabWebhookClient.WebhookInfo;
import de.tum.cit.aet.hephaestus.platform.errors.PublicAddressNotConfirmedException;
import de.tum.cit.aet.hephaestus.platform.security.ScmOrigin;
import de.tum.cit.aet.hephaestus.workspaces.spi.WorkspaceProviderAccounts;
import de.tum.cit.aet.hephaestus.workspaces.spi.WorkspaceProviderAccounts.SourceAccount;
import io.micrometer.core.instrument.Counter;
import io.micrometer.core.instrument.MeterRegistry;
import java.time.Duration;
import java.time.Instant;
import java.util.EnumSet;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import net.javacrumbs.shedlock.core.LockConfiguration;
import net.javacrumbs.shedlock.core.LockProvider;
import net.javacrumbs.shedlock.core.SimpleLock;
import net.javacrumbs.shedlock.spring.annotation.SchedulerLock;
import org.jspecify.annotations.Nullable;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.http.HttpStatus;
import org.springframework.http.HttpStatusCode;
import org.springframework.orm.ObjectOptimisticLockingFailureException;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Service;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import org.springframework.util.Assert;
import org.springframework.web.reactive.function.client.WebClientResponseException;

/**
 * Registers and checks group webhooks. When GitLab refuses a group webhook, each monitored project gets its own webhook.
 * The clients are optional because a deployment can disable GitLab.
 */
@Service
public class GitLabWebhookService implements GitLabSyncSetup {

    private static final Logger log = LoggerFactory.getLogger(GitLabWebhookService.class);
    /** Covers one reconcile of every project of a large group, each with a few 15-second provider calls. */
    private static final Duration RECONCILE_AT_MOST = Duration.ofMinutes(30);

    private static final Set<ConnectionProblemType> REGISTRATION_PROBLEMS =
            EnumSet.of(ConnectionProblemType.WEBHOOK_UNAVAILABLE, ConnectionProblemType.WEBHOOK_AT_OTHER_ADDRESS);

    private final ObjectProvider<GitLabWebhookClient> webhookClientProvider;
    private final GitLabWebhookAddresses addresses;
    private final GitLabWebhookCreation creation;
    private final GitLabProjectWebhooks projectWebhooks;
    private final WorkspaceProviderAccounts accounts;
    private final ConnectionService connectionService;
    private final ProviderResourceRegistrations registrations;
    private final ObjectProvider<GitLabTokenLifecycleService> tokenLifecycle;
    private final ConnectionProblemService problem;
    private final ObjectProvider<LockProvider> locks;
    private final Counter deliveryFailures;

    public GitLabWebhookService(
            ObjectProvider<GitLabWebhookClient> webhookClientProvider,
            GitLabWebhookAddresses addresses,
            GitLabWebhookCreation creation,
            GitLabProjectWebhooks projectWebhooks,
            WorkspaceProviderAccounts accounts,
            ConnectionService connectionService,
            ProviderResourceRegistrations registrations,
            ObjectProvider<GitLabTokenLifecycleService> tokenLifecycle,
            ConnectionProblemService problem,
            ObjectProvider<LockProvider> locks,
            MeterRegistry meters) {
        this.webhookClientProvider = webhookClientProvider;
        this.addresses = addresses;
        this.creation = creation;
        this.projectWebhooks = projectWebhooks;
        this.accounts = accounts;
        this.connectionService = connectionService;
        this.registrations = registrations;
        this.tokenLifecycle = tokenLifecycle;
        this.problem = problem;
        this.locks = locks;
        deliveryFailures = Counter.builder(GitLabConnectionMetricNames.WEBHOOK_DELIVERY_FAILURES)
                .description("GitLab connection checks that found a failed webhook delivery")
                .register(meters);
    }

    @Override
    public void rotateTokenIfNeeded(long workspaceId) {
        var lifecycle = tokenLifecycle.getIfAvailable();
        if (lifecycle != null) lifecycle.check(workspaceId);
    }

    /**
     * Whether this deployment registers webhooks now: it can sign their routes, has the GitLab webhook client and may
     * change something at a provider.
     */
    boolean isRegistrationEnabled() {
        return addresses.isConfigured() && webhookClientProvider.getIfAvailable() != null && creation.isAllowed();
    }

    /**
     * Whether the workspace's connection has no webhook where it needs one, or a webhook that it no longer needs. It asks
     * GitLab nothing. While GitLab refuses the credential, while the credential cannot be read, or while a webhook posts to
     * another public address, only {@link #checkWebhookHealth()} tries again.
     */
    boolean hasMissingHooks(long workspaceId) {
        var registration = activeRegistration(workspaceId);
        return registration != null
                && !registration.waitsForCheck()
                && projectWebhooks.areMissing(
                        workspaceId,
                        registration.connectionId(),
                        registration.credentialsGeneration(),
                        registration.hooks(),
                        registration.projectsWithoutWebhook());
    }

    /**
     * Registers the connection's own webhooks for the current routing key, idempotently.
     *
     * <p>Each webhook gets its identity before GitLab creates it. Its URL names the connection, the key and the signed
     * route, and its token is the deterministic {@link GitLabWebhookSecretToken} for that route, so a stored webhook can be
     * compared with what GitLab reports. A webhook is never edited: the stored one is kept, or a new webhook replaces it. The
     * new one is stored only if the connection is still the one this registration started from, so a slower
     * registration under an older key cannot replace a newer webhook. The transaction that stores it also captures the
     * removal of the replaced webhook, so a failed registration keeps the old one. A stored webhook of an unknown key is left
     * alone.
     *
     * <p>While a stored webhook posts to another public address, nothing is registered or released: a restored copy of the
     * database holds the webhooks, and the token, of the instance that it was copied from. After an instance admin
     * confirmed a move to this address, such a webhook is this instance's, and a new one replaces it.
     *
     * <p>While no address is stored, a webhook that GitLab reports decides which one the database belongs to
     * ({@link InstanceWebhooks}). Until then nothing is sent.
     *
     * @param workspace the workspace to register a webhook for
     * @return result indicating success or failure with reason
     */
    public GitLabWebhookRegistrationResult registerWebhook(SourceAccount workspace) {
        return registerWebhook(workspace, false);
    }

    /**
     * {@link #registerWebhook(SourceAccount)}. With {@code verify}, it also reads each stored project webhook back and
     * replaces one that GitLab deleted or disabled.
     */
    private GitLabWebhookRegistrationResult registerWebhook(SourceAccount workspace, boolean verify) {
        Assert.state(
                !TransactionSynchronizationManager.isActualTransactionActive(),
                "Provider calls require no active transaction");
        Long connectionId = connectionService
                .findActive(workspace.id(), IntegrationKind.GITLAB)
                .map(Connection::getId)
                .orElse(null);
        if (connectionId == null) {
            return GitLabWebhookRegistrationResult.skipped(GitLabWebhookRegistrationResult.Reason.NOT_GITLAB);
        }
        LockProvider provider = locks.getIfAvailable();
        if (provider == null) {
            return GitLabWebhookRegistrationResult.skipped(GitLabWebhookRegistrationResult.Reason.CLIENT_UNAVAILABLE);
        }
        // A connection start and both schedules reconcile the same webhooks. Each reads the stored webhooks and
        // then writes them back, so two at once could drop a webhook the other recorded and leave it at GitLab.
        Optional<SimpleLock> lock = provider.lock(new LockConfiguration(
                Instant.now(), "gitlab-webhook-" + connectionId, RECONCILE_AT_MOST, Duration.ZERO));
        if (lock.isEmpty()) {
            return GitLabWebhookRegistrationResult.skipped(GitLabWebhookRegistrationResult.Reason.IN_PROGRESS);
        }
        try {
            return reconcile(workspace, verify);
        } finally {
            lock.get().unlock();
        }
    }

    private GitLabWebhookRegistrationResult reconcile(SourceAccount workspace, boolean verify) {
        // The generations come first, so they are never newer than the settings that this reconcile acts on.
        Optional<Connection> connection = connectionService.findActive(workspace.id(), IntegrationKind.GITLAB);
        Optional<GitLabConfig> configOpt = connectionService
                .findActiveConfig(workspace.id(), IntegrationKind.GITLAB)
                .map(GitLabConfig.class::cast);
        if (configOpt.isEmpty() || connection.isEmpty()) {
            return GitLabWebhookRegistrationResult.skipped(GitLabWebhookRegistrationResult.Reason.NOT_GITLAB);
        }

        if (!addresses.isConfigured()) {
            return GitLabWebhookRegistrationResult.skipped(
                    GitLabWebhookRegistrationResult.Reason.ROUTING_SECRET_MISSING);
        }

        var client = webhookClientProvider.getIfAvailable();
        if (client == null) {
            return GitLabWebhookRegistrationResult.skipped(GitLabWebhookRegistrationResult.Reason.CLIENT_UNAVAILABLE);
        }

        Long scopeId = workspace.id();
        String accountLogin = workspace.accountLogin();
        if (accountLogin == null || accountLogin.isBlank()) {
            return GitLabWebhookRegistrationResult.skipped(GitLabWebhookRegistrationResult.Reason.GROUP_PATH_MISSING);
        }
        GitLabConfig config = configOpt.get();
        Optional<String> origin = ScmOrigin.of(config.serverUrl());
        Long connectionId = connection.get().getId();
        if (origin.isEmpty() || connectionId == null) {
            return GitLabWebhookRegistrationResult.skipped(
                    GitLabWebhookRegistrationResult.Reason.CONNECTION_NOT_CONFIGURED);
        }
        WebhookSet stored = registrations.hooks(scopeId, connectionId);

        try {
            long groupId = config.gitlabGroupId();
            var target = new GitLabWebhookTarget(
                    scopeId,
                    connectionId,
                    connection.get().getLifecycleGeneration(),
                    connection.get().getCredentialsGeneration(),
                    origin.get(),
                    groupId,
                    accountLogin);

            // A stored group webhook that still exists stays in use, whatever the listing answers. A connection on
            // project webhooks stays on them: the tier that refused group webhooks still refuses them.
            Hook groupHook = stored.single().orElse(null);
            Optional<WebhookInfo> live = groupHook == null
                    ? Optional.empty()
                    : client.getGroupWebhook(scopeId, groupId, Long.parseLong(groupHook.nativeId()));
            Optional<Integer> groupRefusal = !stored.projectHooks().isEmpty()
                    ? Optional.of(0)
                    : live.isPresent() ? Optional.empty() : groupHookRefusal(client, scopeId, groupId);
            if (groupRefusal.isPresent()) {
                // A stored URL does not show that somebody changed the webhook, so a shown problem is checked at
                // GitLab.
                boolean verifyAll = verify
                        || connection.get().hasReported(ConnectionProblemType.WEBHOOK_UNAVAILABLE)
                        || connection.get().hasReported(ConnectionProblemType.WEBHOOK_AT_OTHER_ADDRESS);
                GitLabWebhookRegistrationResult result =
                        projectWebhooks.reconcile(client, target, stored, verifyAll, groupRefusal.get());
                reportAvailability(connection.get(), scopeId, result);
                return result;
            }

            // A group webhook registered by a 1.0 release candidate records no ownership. If it posts to exactly the
            // route that a release candidate gave this connection, the URL that GitLab reports is its ownership. At any
            // other URL it stays unowned, because someone may have changed it. Remove this with the rc-to-1.0 cutover
            // code (#4559).
            if (groupHook != null
                    && live.isPresent()
                    && groupHook.ownershipHash() == null
                    && addresses.isReleaseCandidateHook(
                            target, stored, groupHook, live.get().url())) {
                String recorded = ProviderResourceAdapter.fingerprint(live.get().url());
                if (!registrations.recordOwnership(
                        scopeId, connectionId, connection.get().getVersion(), groupHook.id(), recorded)) {
                    return GitLabWebhookRegistrationResult.skipped(GitLabWebhookRegistrationResult.Reason.SUPERSEDED);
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
                Optional<GitLabWebhookRegistrationResult> left = state.leftAlone();
                if (left.isPresent()) {
                    reportAvailability(connection.get(), scopeId, left.get());
                    return left.get();
                }
                if (state == HookState.CURRENT) {
                    log.debug(
                            "Webhook already registered: workspaceId={}, webhookId={}", scopeId, groupHook.nativeId());
                    var result = GitLabWebhookRegistrationResult.success(Long.parseLong(groupHook.nativeId()), groupId);
                    reportAvailability(connection.get(), scopeId, result);
                    return result;
                }
            }

            Draft draft = addresses.draft(target, UUID.randomUUID(), null);
            UUID operation = creation.begin(target, stored, draft);
            Hook created = creation.create(
                    target,
                    operation,
                    draft,
                    hook -> client.registerGroupWebhook(scopeId, groupId, hook),
                    () -> client.listGroupWebhooks(scopeId, groupId));

            // The replaced webhook is retired here, with the adoption. A superseded creation is captured for removal.
            if (!registrations.completeRegistration(
                    scopeId,
                    connectionId,
                    operation,
                    GitLabWebhookCreation.resource(target, created),
                    ignored -> WebhookSet.group(draft.registration(), created))) {
                log.info("Webhook registration superseded by a concurrent one: workspaceId={}", scopeId);
                return GitLabWebhookRegistrationResult.skipped(GitLabWebhookRegistrationResult.Reason.SUPERSEDED);
            }

            long webhookId = Long.parseLong(created.nativeId());
            log.info("Registered webhook: workspaceId={}, groupId={}, webhookId={}", scopeId, groupId, webhookId);
            var result = GitLabWebhookRegistrationResult.success(webhookId, groupId);
            reportAvailability(connection.get(), scopeId, result);
            return result;
        } catch (ObjectOptimisticLockingFailureException changed) {
            return GitLabWebhookRegistrationResult.skipped(GitLabWebhookRegistrationResult.Reason.SUPERSEDED);
        } catch (PublicAddressNotConfirmedException stopped) {
            // The stored webhooks stay as they are, and the connection has no problem of its own.
            return GitLabWebhookRegistrationResult.skipped(
                    GitLabWebhookRegistrationResult.Reason.PUBLIC_ADDRESS_NOT_CONFIRMED);
        } catch (ProviderReply.ThrottleException limited) {
            return registrationFailed(scopeId, HttpStatus.TOO_MANY_REQUESTS);
        } catch (WebClientResponseException e) {
            if (GitLabWebhookClient.isLastingRefusal(e.getStatusCode())
                    && registrations.hooks(scopeId, connectionId).hooks().isEmpty()) {
                projectWebhooks.rememberRefusal(
                        scopeId, connectionId, connection.get().getCredentialsGeneration());
                problem.reportRefusedWebhooks(connectionId, scopeId, Set.of());
            }
            return registrationFailed(scopeId, e.getStatusCode());
        }
    }

    /** A provider error response can echo the webhook secret or private request data, so only its status is used. */
    private static GitLabWebhookRegistrationResult registrationFailed(long scopeId, HttpStatusCode status) {
        log.atWarn()
                .addKeyValue("event.name", "integration.webhook.registration.failed")
                .addKeyValue("integration.kind", IntegrationKind.GITLAB)
                .addKeyValue("workspace.id", scopeId)
                .addKeyValue("http.response.status_code", status.value())
                .log("GitLab webhook registration failed");
        return GitLabWebhookRegistrationResult.failed(
                GitLabWebhookClient.isPermissionOrNotFoundError(status)
                        ? GitLabWebhookRegistrationResult.Reason.PERMISSION_DENIED
                        : GitLabWebhookRegistrationResult.Reason.API_ERROR,
                status.value());
    }

    /**
     * The status with which GitLab refused group webhooks, or empty when it lists them. Community Edition has no group
     * webhook API (404), and an unlicensed instance or a token without the Owner role is refused (403). Project webhooks need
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
     * Records which webhooks GitLab refused, or that it refused none. A transient error records nothing, so it never claims
     * that GitLab cannot deliver.
     */
    private void reportAvailability(Connection connection, long scopeId, GitLabWebhookRegistrationResult result) {
        ConnectionProblemType found = switch (result.reason()) {
            case HOOKS_REFUSED -> ConnectionProblemType.WEBHOOK_UNAVAILABLE;
            // A project that keeps its earlier webhook still delivers.
            case PROJECT_HOOKS_INCOMPLETE ->
                result.projectsWithoutHook().isEmpty() ? null : ConnectionProblemType.WEBHOOK_UNAVAILABLE;
            case OTHER_PUBLIC_ADDRESS -> ConnectionProblemType.WEBHOOK_AT_OTHER_ADDRESS;
            default -> null;
        };
        long connectionId = connection.getId();
        if (found == ConnectionProblemType.WEBHOOK_UNAVAILABLE) {
            problem.reportRefusedWebhooks(connectionId, scopeId, result.projectsWithoutHook());
        } else if (found != null && !connection.hasReported(found)) {
            problem.report(connectionId, scopeId, found, false);
        }
        if (found == null
                && !result.registered()
                && result.reason() != GitLabWebhookRegistrationResult.Reason.PROJECT_HOOKS_INCOMPLETE) return;
        // GitLab refuses a webhook only after no stored webhook showed another address, so one problem ends the other.
        // The connection read before the provider calls only spares a write; the problem service decides under lock.
        for (var type : REGISTRATION_PROBLEMS) {
            if (type != found && connection.hasReported(type)) problem.report(connectionId, scopeId, type, true);
        }
    }

    /** @param waitsForCheck whether a known problem leaves the webhooks to the health check */
    private record Registration(
            long connectionId,
            long credentialsGeneration,
            GitLabConfig config,
            WebhookSet hooks,
            Set<Long> projectsWithoutWebhook,
            boolean waitsForCheck) {}

    private @Nullable Registration activeRegistration(long workspaceId) {
        var connection = connectionService
                .findActive(workspaceId, IntegrationKind.GITLAB)
                .orElse(null);
        Long id = connection == null ? null : connection.getId();
        if (connection == null || id == null || !(connection.getConfig() instanceof GitLabConfig config)) return null;
        return new Registration(
                id,
                connection.getCredentialsGeneration(),
                config,
                registrations.hooks(workspaceId, id),
                connection.projectsWithoutWebhook(),
                connection.getCredentialsReencryptionFailedAt() != null
                        || connection.hasReported(ConnectionProblemType.CREDENTIAL_REFUSED)
                        || connection.hasReported(ConnectionProblemType.WEBHOOK_AT_OTHER_ADDRESS));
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
        var failures = EnumSet.noneOf(ConnectionProblemType.class);
        if (observations.contains(Delivery.CONNECTION_ERROR))
            failures.add(ConnectionProblemType.WEBHOOK_CONNECTION_ERROR);
        if (observations.contains(Delivery.HTTP_ERROR)) failures.add(ConnectionProblemType.WEBHOOK_HTTP_ERROR);

        if (!failures.isEmpty()) {
            deliveryFailures.increment();
            log.atWarn()
                    .addKeyValue("event.name", "integration.webhook.delivery.failed")
                    .addKeyValue("workspace.id", workspaceId)
                    .addKeyValue("reason", failures)
                    .log("GitLab reported a failed webhook delivery");
        }
        problem.observeDeliveries(
                connectionId, workspaceId, registration.hooks(), failures, !observations.contains(Delivery.UNKNOWN));
    }

    /**
     * Periodic health check for GitLab webhooks.
     * <p>
     * GitLab auto-disables webhooks after 40 consecutive failures. This scheduled
     * method reads back every stored webhook and replaces one that was deleted or disabled externally, or that an
     * earlier version registered without its own identity. It also asks GitLab again for each webhook that GitLab refused.
     * <p>
     * Runs two minutes after start, because the receiver refuses the deliveries of a webhook without its own identity,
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
                if (registration == null) continue;
                GitLabWebhookRegistrationResult result = registerWebhook(workspace, true);
                if (result.registered()
                        || result.reason() == GitLabWebhookRegistrationResult.Reason.PROJECT_HOOKS_INCOMPLETE
                        || result.reason() == GitLabWebhookRegistrationResult.Reason.GROUP_HOOK_KEPT) {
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

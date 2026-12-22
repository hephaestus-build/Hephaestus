package de.tum.cit.aet.hephaestus.connections.scm.gitlab;

import de.tum.cit.aet.hephaestus.accounts.identity.spi.IntegrationKind;
import de.tum.cit.aet.hephaestus.connections.api.ConnectionHookQueries;
import de.tum.cit.aet.hephaestus.connections.api.HookSet;
import de.tum.cit.aet.hephaestus.connections.api.HookSet.Hook;
import de.tum.cit.aet.hephaestus.connections.api.IntegrationAttention;
import de.tum.cit.aet.hephaestus.connections.api.IntegrationAttentionChangedEvent.Problem;
import de.tum.cit.aet.hephaestus.connections.connection.Connection;
import de.tum.cit.aet.hephaestus.connections.connection.ConnectionConfig.GitLabConfig;
import de.tum.cit.aet.hephaestus.connections.connection.ConnectionConfig.WebhookFailure;
import de.tum.cit.aet.hephaestus.connections.connection.ConnectionService;
import de.tum.cit.aet.hephaestus.connections.connection.ConnectionSettings;
import de.tum.cit.aet.hephaestus.connections.provider.ProviderResourceAdapter;
import de.tum.cit.aet.hephaestus.connections.provider.ProviderResourceAdapter.Resource;
import de.tum.cit.aet.hephaestus.connections.provider.ProviderResourceAdapter.ResourceType;
import de.tum.cit.aet.hephaestus.connections.repair.ProviderResourceRegistrations;
import de.tum.cit.aet.hephaestus.connections.scm.gitlab.GitLabWebhookClient.Delivery;
import de.tum.cit.aet.hephaestus.connections.scm.gitlab.GitLabWebhookClient.HookParent;
import de.tum.cit.aet.hephaestus.connections.scm.gitlab.GitLabWebhookClient.WebhookConfig;
import de.tum.cit.aet.hephaestus.connections.scm.gitlab.GitLabWebhookClient.WebhookInfo;
import de.tum.cit.aet.hephaestus.connections.scm.gitlab.metrics.GitLabConnectionMetrics;
import de.tum.cit.aet.hephaestus.platform.security.ScmOrigin;
import de.tum.cit.aet.hephaestus.platform.web.PublicApiUrls;
import de.tum.cit.aet.hephaestus.workspaces.spi.RepositoryMonitorSources;
import de.tum.cit.aet.hephaestus.workspaces.spi.WorkspaceProviderAccounts;
import de.tum.cit.aet.hephaestus.workspaces.spi.WorkspaceProviderAccounts.SourceAccount;
import io.micrometer.core.instrument.Counter;
import io.micrometer.core.instrument.MeterRegistry;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.UUID;
import java.util.function.Predicate;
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
    private final PublicApiUrls publicApiUrls;
    private final GitLabRouteCredential routeCredential;
    private final WorkspaceProviderAccounts accounts;
    private final ConnectionService connectionService;
    private final ConnectionSettings settings;
    private final ConnectionHookQueries hooks;
    private final ProviderResourceRegistrations registrations;
    private final ObjectProvider<GitLabTokenLifecycleService> tokenLifecycle;
    private final RepositoryMonitorSources monitors;
    private final IntegrationAttention attention;
    private final ObjectProvider<LockProvider> locks;
    private final Counter deliveryFailures;

    public GitLabWebhookService(
            ObjectProvider<GitLabWebhookClient> webhookClientProvider,
            PublicApiUrls publicApiUrls,
            GitLabRouteCredential routeCredential,
            WorkspaceProviderAccounts accounts,
            ConnectionService connectionService,
            ConnectionSettings settings,
            ConnectionHookQueries hooks,
            ProviderResourceRegistrations registrations,
            ObjectProvider<GitLabTokenLifecycleService> tokenLifecycle,
            RepositoryMonitorSources monitors,
            IntegrationAttention attention,
            ObjectProvider<LockProvider> locks,
            MeterRegistry meters) {
        this.webhookClientProvider = webhookClientProvider;
        this.publicApiUrls = publicApiUrls;
        this.routeCredential = routeCredential;
        this.accounts = accounts;
        this.connectionService = connectionService;
        this.settings = settings;
        this.hooks = hooks;
        this.registrations = registrations;
        this.tokenLifecycle = tokenLifecycle;
        this.monitors = monitors;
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
        return routeCredential.isConfigured() && webhookClientProvider.getIfAvailable() != null;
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
     * database holds the hooks, and the token, of the installation that it was copied from.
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

    /** The connection as a reconcile read it before its first provider call. A registration requires the same one. */
    private record Target(
            long workspaceId,
            long connectionId,
            long lifecycleGeneration,
            long credentialsGeneration,
            String origin,
            long groupId,
            String groupPath) {

        GitLabRouteCredential.Route route(UUID registration, UUID hook, @Nullable Long projectId) {
            return new GitLabRouteCredential.Route(
                    connectionId, workspaceId, origin, groupId, groupPath, registration, hook, projectId);
        }
    }

    /** A hook that GitLab does not have yet: its identity, and the URL and token that name it. */
    private record Draft(
            UUID registration, UUID id, @Nullable Long projectId, String url, String token) {
        String ownershipHash() {
            return ProviderResourceAdapter.fingerprint(url);
        }

        Hook created(long nativeId) {
            return new Hook(id, projectId, Long.toString(nativeId), ownershipHash());
        }

        @Override
        public String toString() {
            return "Draft[hook=" + id + "]";
        }
    }

    private Draft draft(Target target, UUID registration, @Nullable Long projectId) {
        UUID id = UUID.randomUUID();
        GitLabRouteCredential.Issued issued = routeCredential.issue(target.route(registration, id, projectId));
        return new Draft(registration, id, projectId, hookUrl(target, issued), issued.token());
    }

    private String hookUrl(Target target, GitLabRouteCredential.Issued issued) {
        return connectionWebhookUrl(target.connectionId()) + issued.keyId() + "/" + issued.routeId();
    }

    /** The URL that a stored hook has under the current key and the connection's current settings. */
    private String expectedUrl(Target target, HookSet set, Hook hook) {
        return hookUrl(
                target,
                routeCredential.issue(
                        target.route(Objects.requireNonNull(set.registration()), hook.id(), hook.projectId())));
    }

    private enum HookState {
        /** Named by the current key and settings, and enabled at GitLab. */
        CURRENT,
        /** The receiver still accepts it until its replacement is stored. */
        OUTDATED,
        /** It delivers nothing that the receiver accepts. */
        BROKEN,
        /** A server with a newer key registered it. */
        UNKNOWN_KEY,
        /** It posts to another public address. */
        ELSEWHERE
    }

    private HookState state(Target target, HookSet set, Hook hook, Optional<WebhookInfo> reported) {
        if (reported.isEmpty()) return HookState.BROKEN;
        WebhookInfo live = reported.get();
        if (!publicApiUrls.hasOwnOrigin(live.url())) return HookState.ELSEWHERE;
        String[] named = ownRoute(live.url(), target.connectionId()).orElse(null);
        if (named == null) return HookState.BROKEN;
        if (!routeCredential.isAccepted(named[0])) return HookState.UNKNOWN_KEY;
        if (live.isDisabled()) return HookState.BROKEN;
        if (live.url().equals(expectedUrl(target, set, hook))
                && ProviderResourceAdapter.fingerprint(live.url()).equals(hook.ownershipHash())) {
            return HookState.CURRENT;
        }
        return routeCredential.names(
                        named[0],
                        named[1],
                        target.route(Objects.requireNonNull(set.registration()), hook.id(), hook.projectId()))
                ? HookState.OUTDATED
                : HookState.BROKEN;
    }

    /** The result for a stored hook that another server can be using. This server leaves it, and its set, alone. */
    private static Optional<WebhookSetupResult> leftAlone(HookState state) {
        return switch (state) {
            case UNKNOWN_KEY -> Optional.of(WebhookSetupResult.skipped(WebhookSetupResult.Reason.ROUTING_KEY_UNKNOWN));
            case ELSEWHERE -> Optional.of(WebhookSetupResult.skipped(WebhookSetupResult.Reason.OTHER_PUBLIC_ADDRESS));
            case CURRENT, OUTDATED, BROKEN -> Optional.empty();
        };
    }

    private WebhookSetupResult reconcile(SourceAccount workspace, boolean verify) {
        // The generations come first, so they are never newer than the settings that this reconcile acts on.
        Optional<Connection> connection = connectionService.findActive(workspace.id(), IntegrationKind.GITLAB);
        Optional<GitLabConfig> configOpt = connectionService.findActiveGitLabConfig(workspace.id());
        if (configOpt.isEmpty() || connection.isEmpty()) {
            return WebhookSetupResult.skipped(WebhookSetupResult.Reason.NOT_GITLAB);
        }

        if (!routeCredential.isConfigured()) {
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
        HookSet stored = hooks.find(scopeId, connectionId);

        try {
            long groupId = config.gitlabGroupId();
            Target target = new Target(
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
                WebhookSetupResult result = registerProjectHooks(client, target, stored, verifyAll, groupRefusal.get());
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
                    && isReleaseCandidateHook(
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
                HookState state = state(target, stored, groupHook, live);
                Optional<WebhookSetupResult> left = leftAlone(state);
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

            Draft draft = draft(target, UUID.randomUUID(), null);
            UUID repair = begin(target, stored, draft);
            create(
                    target,
                    repair,
                    () -> client.registerGroupWebhook(scopeId, groupId, hookConfig(draft.url(), draft.token())));
            long webhookId = listedHook(client.listGroupWebhooks(scopeId, groupId), draft.url());

            // The replaced hook is retired here, with the adoption. A superseded creation is captured for removal.
            Hook created = draft.created(webhookId);
            if (!registrations.completeRegistration(
                    scopeId,
                    connectionId,
                    repair,
                    resource(target, created),
                    ignored -> HookSet.group(draft.registration(), created))) {
                log.info("Webhook registration superseded by a concurrent one: workspaceId={}", scopeId);
                return WebhookSetupResult.skipped(WebhookSetupResult.Reason.SUPERSEDED);
            }

            log.info("Registered webhook: workspaceId={}, groupId={}, webhookId={}", scopeId, groupId, webhookId);
            var result = WebhookSetupResult.success(webhookId, groupId);
            reportAvailability(connection.get(), config, true, scopeId, result);
            return result;
        } catch (ObjectOptimisticLockingFailureException changed) {
            return WebhookSetupResult.skipped(WebhookSetupResult.Reason.SUPERSEDED);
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
     * Records the intent to create one hook, if the connection still holds the hooks of {@code read}. The lease of a
     * reconcile can end before the reconcile does, so another one can have changed them without a new generation.
     */
    private UUID begin(Target target, HookSet read, Draft draft) {
        return registrations.beginRegistration(
                target.workspaceId(),
                target.connectionId(),
                target.lifecycleGeneration(),
                target.credentialsGeneration(),
                read,
                new Resource(
                        IntegrationKind.GITLAB,
                        target.origin(),
                        ResourceType.REGISTRATION,
                        parentId(target, draft.projectId()),
                        draft.id().toString(),
                        draft.ownershipHash()));
    }

    /**
     * Sends the creation of a registered hook. A request that was never sent or that GitLab refused created nothing, so
     * its registration is cancelled. After any other failure, such as a timeout answer, a hook can exist, and the
     * registration stays open for discovery.
     */
    private void create(Target target, UUID registration, Runnable request) {
        try {
            request.run();
        } catch (GitLabWebhookClient.NotSentException notSent) {
            registrations.cancelRegistration(target.workspaceId(), target.connectionId(), registration);
            throw notSent;
        } catch (WebClientResponseException answer) {
            if (GitLabWebhookClient.isRefusal(answer.getStatusCode())) {
                registrations.cancelRegistration(target.workspaceId(), target.connectionId(), registration);
            }
            throw answer;
        }
    }

    /**
     * Keeps one hook on each monitored project. A hook of a project that is no longer monitored is released, and a
     * monitored project without a current hook gets one. A project whose hooks GitLab refuses keeps the hook that it
     * has and is retried later. {@link #replaceGroupHook} replaces a stored group hook.
     *
     * <p>{@code read} holds the hooks as this reconcile read them. Each step passes on what it stored, so the next one
     * starts only if no other writer changed the hooks.
     *
     * @param verify       whether to read back a hook whose stored URL is already the current one. After a refusal,
     *                     the stored hooks can be ones that GitLab lost, so every reconcile reads them back.
     * @param groupRefusal the status that refused group hooks, or 0 when the group already uses project hooks
     */
    private WebhookSetupResult registerProjectHooks(
            GitLabWebhookClient client, Target target, HookSet read, boolean verify, int groupRefusal) {
        long scopeId = target.workspaceId();
        Map<Long, HookState> states = new HashMap<>();
        for (Hook hook : read.projectHooks()) {
            HookState state = projectHookState(client, target, read, hook, verify);
            // One such hook stops the whole set, before the first creation or release.
            Optional<WebhookSetupResult> left = leftAlone(state);
            if (left.isPresent()) return left.get();
            states.put(Objects.requireNonNull(hook.projectId()), state);
        }

        List<Long> monitored =
                monitors.monitoredNativeIds(scopeId).stream().sorted().toList();
        HookSet stored = releaseUnmonitored(target, read, monitored);
        if (stored.target() == HookSet.Target.GROUP) {
            return replaceGroupHook(client, target, stored, monitored, groupRefusal);
        }

        UUID registration = Objects.requireNonNullElseGet(stored.registration(), UUID::randomUUID);
        int hooked = 0;
        int refusals = 0;
        int lastRefusal = groupRefusal;
        for (long projectId : monitored) {
            HookState state = states.get(projectId);
            if (state == HookState.CURRENT) {
                hooked++;
                continue;
            }
            try {
                stored = registerProjectHook(client, target, stored, draft(target, registration, projectId), projectId);
                hooked++;
            } catch (WebClientResponseException e) {
                lastRefusal = refusal(target, e);
                refusals++;
                if (state == HookState.OUTDATED) hooked++;
            }
        }
        return projectHooksResult(target, hooked, refusals, lastRefusal);
    }

    /** A project whose hooks GitLab does not show has no hook that this connection can rely on. */
    private HookState projectHookState(
            GitLabWebhookClient client, Target target, HookSet set, Hook hook, boolean verify) {
        if (!verify
                && ProviderResourceAdapter.fingerprint(expectedUrl(target, set, hook))
                        .equals(hook.ownershipHash())) {
            return HookState.CURRENT;
        }
        try {
            return state(
                    target,
                    set,
                    hook,
                    client.getProjectWebhook(
                            target.workspaceId(),
                            Objects.requireNonNull(hook.projectId()),
                            Long.parseLong(hook.nativeId())));
        } catch (WebClientResponseException e) {
            if (!GitLabWebhookClient.isPermissionOrNotFoundError(e.getStatusCode())) throw e;
            return HookState.BROKEN;
        }
    }

    private static WebhookSetupResult projectHooksResult(Target target, int hooked, int refusals, int lastRefusal) {
        if (refusals == 0) {
            log.info(
                    "Project hooks registered: workspaceId={}, groupId={}, projects={}",
                    target.workspaceId(),
                    target.groupId(),
                    hooked);
            return WebhookSetupResult.projectHooks(target.groupId());
        }
        return WebhookSetupResult.failed(
                hooked == 0
                        ? WebhookSetupResult.Reason.HOOKS_REFUSED
                        : WebhookSetupResult.Reason.PROJECT_HOOKS_INCOMPLETE,
                lastRefusal);
    }

    /** The status with which GitLab refused the hooks of one project; any other failure is thrown again. */
    private static int refusal(Target target, WebClientResponseException e) {
        if (!GitLabWebhookClient.isPermissionOrNotFoundError(e.getStatusCode())) throw e;
        int status = e.getStatusCode().value();
        log.atWarn()
                .addKeyValue("event.name", "integration.webhook.registration.failed")
                .addKeyValue("integration.kind", IntegrationKind.GITLAB)
                .addKeyValue("workspace.id", target.workspaceId())
                .addKeyValue("http.response.status_code", status)
                .log("GitLab refused a project hook");
        return status;
    }

    /**
     * Registers the hook of one project, in place of the one that the project has. The listing comes first, so a
     * project whose hooks GitLab refuses leaves no registration behind.
     *
     * @return {@code read} with the hook
     */
    private HookSet registerProjectHook(
            GitLabWebhookClient client, Target target, HookSet read, Draft draft, long projectId) {
        client.listProjectWebhooks(target.workspaceId(), projectId);
        UUID repair = begin(target, read, draft);
        Hook created = createProjectHook(client, target, repair, draft, projectId);
        if (!registrations.completeRegistration(
                target.workspaceId(),
                target.connectionId(),
                repair,
                resource(target, created),
                held -> held.withProjectHook(draft.registration(), created))) {
            throw new ObjectOptimisticLockingFailureException(GitLabConfig.class, target.connectionId());
        }
        return read.withProjectHook(draft.registration(), created);
    }

    private Hook createProjectHook(
            GitLabWebhookClient client, Target target, UUID repair, Draft draft, long projectId) {
        long scopeId = target.workspaceId();
        create(
                target,
                repair,
                () -> client.registerProjectWebhook(scopeId, projectId, hookConfig(draft.url(), draft.token())));
        return draft.created(listedHook(client.listProjectWebhooks(scopeId, projectId), draft.url()));
    }

    /**
     * Replaces a stored group hook with one hook on each monitored project. The new set is adopted in one transaction
     * after every hook of it exists. Until then the group hook stays in use. It also stays when a creation fails, when
     * GitLab refuses only some of the projects, or when no project is monitored; new hooks are then removed. A stored
     * group hook can serve every project: GitLab also answers 404 for a hook that it only hides.
     */
    private WebhookSetupResult replaceGroupHook(
            GitLabWebhookClient client, Target target, HookSet stored, List<Long> monitored, int groupRefusal) {
        long scopeId = target.workspaceId();
        List<Long> accepting = new ArrayList<>();
        int lastRefusal = groupRefusal;
        // GitLab answers for every project before the first hook is created.
        for (long projectId : monitored) {
            try {
                client.listProjectWebhooks(scopeId, projectId);
                accepting.add(projectId);
            } catch (WebClientResponseException e) {
                lastRefusal = refusal(target, e);
            }
        }
        if (!accepting.isEmpty() && accepting.size() < monitored.size()) return incomplete(lastRefusal);

        UUID registration = UUID.randomUUID();
        Map<UUID, Resource> created = new LinkedHashMap<>();
        List<Hook> projectHooks = new ArrayList<>();
        boolean refused = false;
        try {
            for (long projectId : accepting) {
                Draft draft = draft(target, registration, projectId);
                UUID repair = begin(target, stored, draft);
                try {
                    Hook hook = createProjectHook(client, target, repair, draft, projectId);
                    created.put(repair, resource(target, hook));
                    projectHooks.add(hook);
                } catch (WebClientResponseException e) {
                    lastRefusal = refusal(target, e);
                    refused = true;
                }
                if (refused && !created.isEmpty()) {
                    discard(target, created);
                    return incomplete(lastRefusal);
                }
            }
            if (created.isEmpty())
                return WebhookSetupResult.failed(WebhookSetupResult.Reason.HOOKS_REFUSED, lastRefusal);
            if (!registrations.completeRegistrations(
                    scopeId, target.connectionId(), created, ignored -> HookSet.projects(registration, projectHooks))) {
                return WebhookSetupResult.skipped(WebhookSetupResult.Reason.SUPERSEDED);
            }
        } catch (RuntimeException failure) {
            discard(target, created);
            throw failure;
        }
        return projectHooksResult(target, created.size(), 0, 0);
    }

    private static WebhookSetupResult incomplete(int refusal) {
        return WebhookSetupResult.failed(WebhookSetupResult.Reason.PROJECT_HOOKS_INCOMPLETE, refusal);
    }

    /** Captures the removal of hooks that a failed replacement created. One that fails here is left to discovery. */
    private void discard(Target target, Map<UUID, Resource> created) {
        created.forEach((registration, hook) -> {
            try {
                registrations.discardRegistration(target.workspaceId(), target.connectionId(), registration, hook);
            } catch (RuntimeException e) {
                log.warn(
                        "Could not discard a new project hook: workspaceId={}, failure={}",
                        target.workspaceId(),
                        e.getClass().getSimpleName());
            }
        });
    }

    /**
     * Captures the removal of the hook of each project that is no longer monitored, and forgets it. A group hook is
     * never one of them: only its replacement or a disconnect releases it.
     */
    private HookSet releaseUnmonitored(Target target, HookSet read, List<Long> monitored) {
        Predicate<Hook> released = hook -> hook.projectId() != null && !monitored.contains(hook.projectId());
        HookSet kept = read.without(released);
        if (kept.equals(read)) return read;
        registrations.releaseHooks(
                target.workspaceId(),
                target.connectionId(),
                target.lifecycleGeneration(),
                target.credentialsGeneration(),
                read,
                released);
        return kept;
    }

    private static String parentId(Target target, @Nullable Long projectId) {
        return projectId == null
                ? Long.toString(target.groupId())
                : GitLabHeldResources.projectParent(target.groupId(), projectId);
    }

    private static Resource resource(Target target, Hook hook) {
        return new Resource(
                IntegrationKind.GITLAB,
                target.origin(),
                hook.projectId() == null ? ResourceType.GROUP_HOOK : ResourceType.PROJECT_HOOK,
                parentId(target, hook.projectId()),
                hook.nativeId(),
                hook.ownershipHash());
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

    private static WebhookConfig hookConfig(String url, String token) {
        return new WebhookConfig(
                url,
                token,
                true, // merge_requests_events
                true, // issues_events
                true, // confidential_issues_events
                true, // note_events
                true, // confidential_note_events
                true, // push_events
                false, // tag_push_events: no handler reads tag pushes
                true, // pipeline_events
                true, // milestone_events
                true, // member_events
                true, // subgroup_events
                true, // project_events
                true // enable_ssl_verification
                );
    }

    /** The lowest id of the listed hooks with exactly {@code url}. */
    private static long listedHook(List<WebhookInfo> hooks, String url) {
        return matching(hooks, url).stream()
                .findFirst()
                .orElseThrow(() -> new IllegalStateException("Registered webhook is not listed"))
                .id();
    }

    private static List<WebhookInfo> matching(List<WebhookInfo> hooks, String webhookUrl) {
        return hooks.stream()
                .filter(hook -> webhookUrl.equals(hook.url()))
                .sorted(Comparator.comparingLong(WebhookInfo::id))
                .toList();
    }

    /** The key id and the route id in {@code url} when it is one of this connection's own hooks. */
    private Optional<String[]> ownRoute(String url, long connectionId) {
        String prefix = connectionWebhookUrl(connectionId);
        if (!url.startsWith(prefix)) {
            return Optional.empty();
        }
        String[] segments = url.substring(prefix.length()).split("/", -1);
        return segments.length == 2 ? Optional.of(segments) : Optional.empty();
    }

    /** Whether {@code url} is exactly the one that a release candidate gave this connection, under an accepted key. */
    private boolean isReleaseCandidateHook(Target target, HookSet set, Hook hook, String url) {
        var route = target.route(Objects.requireNonNull(set.registration()), hook.id(), null);
        return ownRoute(url, target.connectionId())
                .filter(named -> routeCredential.namesReleaseCandidateHook(named[0], named[1], route))
                .isPresent();
    }

    private String connectionWebhookUrl(long connectionId) {
        return publicApiUrls
                .originUri(GitLabConnectionWebhookController.PATH_PREFIX + "{connectionId}/", connectionId)
                .toString();
    }

    private record Registration(long connectionId, GitLabConfig config, HookSet hooks) {}

    private @Nullable Registration activeRegistration(long workspaceId) {
        var connection = connectionService
                .findActive(workspaceId, IntegrationKind.GITLAB)
                .orElse(null);
        Long id = connection == null ? null : connection.getId();
        if (connection == null || id == null || !(connection.getConfig() instanceof GitLabConfig config)) return null;
        return new Registration(id, config, hooks.find(workspaceId, id));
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
                    current ->
                            config.equals(current) && registration.hooks().equals(hooks.find(workspaceId, connectionId))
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
        if (client == null || !routeCredential.isConfigured()) {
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

package de.tum.cit.aet.hephaestus.connections.scm.gitlab;

import de.tum.cit.aet.hephaestus.accounts.identity.spi.IntegrationKind;
import de.tum.cit.aet.hephaestus.connections.api.IntegrationAttention;
import de.tum.cit.aet.hephaestus.connections.api.IntegrationAttentionChangedEvent.Problem;
import de.tum.cit.aet.hephaestus.connections.connection.Connection;
import de.tum.cit.aet.hephaestus.connections.connection.ConnectionConfig.GitLabConfig;
import de.tum.cit.aet.hephaestus.connections.connection.ConnectionConfig.GitLabProjectHook;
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
import java.util.Comparator;
import java.util.HashSet;
import java.util.List;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.function.Supplier;
import java.util.stream.Collectors;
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
    private static final String RESOURCE_QUERY = "?hephaestus_resource=";
    /** Covers one reconcile of every project of a large group, each with a few 15-second provider calls. */
    private static final Duration RECONCILE_AT_MOST = Duration.ofMinutes(30);

    private final ObjectProvider<GitLabWebhookClient> webhookClientProvider;
    private final PublicApiUrls publicApiUrls;
    private final GitLabRouteCredential routeCredential;
    private final WorkspaceProviderAccounts accounts;
    private final ConnectionService connectionService;
    private final ConnectionSettings settings;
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
        return connectionService
                .findActiveGitLabConfig(workspaceId)
                .map(config -> {
                    if (!config.projectHooks().isEmpty()) return HookWork.RECONCILE_PROJECTS;
                    if (config.gitlabWebhookId() == null && config.webhooksRefusedAt() == null)
                        return HookWork.INITIALIZE;
                    return HookWork.NONE;
                })
                .orElse(HookWork.NONE);
    }

    /**
     * Registers the connection's own group hook for the current routing key, idempotently.
     *
     * <p>The hook URL names the connection, the key and the signed route, and its token is the deterministic
     * {@link GitLabRouteCredential} for them, so every registration of one route produces the same hook. A hook is
     * never edited: an exact URL is adopted, anything else gets a new hook. Its id is recorded only if the stored id is
     * still the one this registration started from, so a slower registration under an older key cannot replace a newer
     * hook. Only then is the replaced hook deleted, and only when its ownership is recorded and it still has the
     * recorded URL; a hook an operator created and hooks of an unknown key are left alone.
     *
     * @param workspace the workspace to register a webhook for
     * @return result indicating success or failure with reason
     */
    @Override
    public WebhookSetupResult registerWebhook(SourceAccount workspace) {
        return registerWebhook(workspace, false);
    }

    /**
     * {@link #registerWebhook(SourceAccount)}; with {@code verify}, it also reads each stored project hook back and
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
        Optional<GitLabConfig> configOpt = connectionService.findActiveGitLabConfig(workspace.id());
        Optional<Connection> connection = connectionService.findActive(workspace.id(), IntegrationKind.GITLAB);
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
        Long storedWebhookId = config.gitlabWebhookId();

        try {
            long groupId = config.gitlabGroupId();
            var route = new GitLabRouteCredential.Route(connectionId, scopeId, origin.get(), groupId, accountLogin);
            GitLabRouteCredential.Issued issued = routeCredential.issue(route);
            String webhookUrl = connectionWebhookUrl(connectionId) + issued.keyId() + "/" + issued.routeId();

            // A stored group hook that still exists stays in use, whatever the listing answers. A connection on
            // project hooks stays on them: the tier that refused group hooks still refuses them.
            Optional<WebhookInfo> stored = storedWebhookId == null
                    ? Optional.empty()
                    : client.getGroupWebhook(scopeId, groupId, storedWebhookId);
            Optional<Integer> groupRefusal = !config.projectHooks().isEmpty()
                    ? Optional.of(0)
                    : stored.isPresent() ? Optional.empty() : groupHookRefusal(client, scopeId, groupId);
            if (groupRefusal.isPresent()) {
                WebhookSetupResult result = registerProjectHooks(
                        client,
                        scopeId,
                        connectionId,
                        origin.get(),
                        config,
                        webhookUrl,
                        issued.token(),
                        verify,
                        groupRefusal.get());
                reportAvailability(connection.get(), config, scopeId, result);
                return result;
            }

            // A group hook registered by an early 1.0 release candidate records no ownership. If it posts to exactly
            // this route under a key this server accepts, the URL that GitLab reports is its ownership. At any other
            // URL it stays unowned, because someone may have changed it. Remove this with the rc-to-1.0 cutover code
            // (#4559).
            String ownership = config.webhookOwnershipHash();
            Long version = connection.get().getVersion();
            if (stored.isPresent()
                    && ownership == null
                    && connection.get().getConfig() instanceof GitLabConfig read
                    && Objects.equals(read.gitlabWebhookId(), storedWebhookId)
                    && read.webhookOwnershipHash() == null
                    && namesRoute(stored.get().url(), route)) {
                long hookId = stored.get().id();
                String recorded =
                        ProviderResourceAdapter.fingerprint(stored.get().url());
                if (!registrations.recordOwnership(scopeId, connectionId, version, cfg -> {
                    if (!(cfg instanceof GitLabConfig gitlab))
                        throw new IllegalStateException("Expected GitLab config");
                    // Only the hook that was read, and only while it has no ownership.
                    if (!Objects.equals(gitlab.gitlabWebhookId(), hookId) || gitlab.webhookOwnershipHash() != null) {
                        return gitlab;
                    }
                    return gitlab.withWebhookOwnership(hookId, recorded, gitlab.webhookOwnershipMarker());
                })) {
                    return WebhookSetupResult.skipped(WebhookSetupResult.Reason.SUPERSEDED);
                }
                ownership = recorded;
                log.info("Recorded the ownership of a webhook: workspaceId={}, webhookId={}", scopeId, hookId);
            }

            // Step 2: The stored hook is this route's own hook: nothing to do. A hook of this connection under a key
            // this server does not know was recorded by a server that is already on a newer key: leave it to that one.
            if (stored.isPresent()
                    && !stored.get().isDisabled()
                    && (webhookUrl.equals(stored.get().url())
                            || stored.get().url().startsWith(webhookUrl + "?"))
                    && ProviderResourceAdapter.fingerprint(stored.get().url()).equals(ownership)) {
                log.debug(
                        "Webhook already registered: workspaceId={}, webhookId={}",
                        scopeId,
                        stored.get().id());
                reportAvailability(
                        connection.get(),
                        config,
                        scopeId,
                        WebhookSetupResult.success(stored.get().id(), groupId));
                return WebhookSetupResult.success(stored.get().id(), groupId);
            }
            Optional<String> storedKeyId = stored.flatMap(hook -> ownKeyId(hook.url(), connectionId));
            if (storedKeyId.isPresent() && !routeCredential.isAccepted(storedKeyId.get())) {
                return WebhookSetupResult.skipped(WebhookSetupResult.Reason.ROUTING_KEY_UNKNOWN);
            }

            if (storedWebhookId != null) registrations.retireCurrentHook(scopeId, connectionId);
            String marker = UUID.randomUUID().toString();
            webhookUrl += RESOURCE_QUERY + marker;
            String registrationUrl = webhookUrl;
            String ownershipHash = ProviderResourceAdapter.fingerprint(registrationUrl);
            UUID registration = registrations.beginRegistration(
                    scopeId,
                    connectionId,
                    new Resource(
                            IntegrationKind.GITLAB,
                            origin.get(),
                            ResourceType.REGISTRATION,
                            Long.toString(groupId),
                            marker,
                            ownershipHash));

            long webhookId = adoptOrRegister(
                    client, scopeId, groupId, webhookUrl, () -> hookConfig(registrationUrl, issued.token()));

            // A superseded creation stays discoverable through its committed registration marker.
            if (!registrations.completeRegistration(scopeId, connectionId, registration, cfg -> {
                if (!(cfg instanceof GitLabConfig gitlab)) throw new IllegalStateException("Expected GitLab config");
                return gitlab.withWebhookOwnership(webhookId, ownershipHash, marker);
            })) {
                log.info("Webhook registration superseded by a concurrent one: workspaceId={}", scopeId);
                return WebhookSetupResult.skipped(WebhookSetupResult.Reason.SUPERSEDED);
            }

            log.info("Registered webhook: workspaceId={}, groupId={}, webhookId={}", scopeId, groupId, webhookId);
            reportAvailability(connection.get(), config, scopeId, WebhookSetupResult.success(webhookId, groupId));
            return WebhookSetupResult.success(webhookId, groupId);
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
     * Keeps one hook on each monitored project, all under one ownership marker. A hook under another key or marker,
     * and the group hook, are released first; a hook of a project that is no longer monitored is released; a monitored
     * project without a hook gets one. A project whose hooks GitLab refuses is skipped and retried later.
     *
     * @param groupRefusal the status that refused group hooks, or 0 when the group already uses project hooks
     */
    private WebhookSetupResult registerProjectHooks(
            GitLabWebhookClient client,
            Long scopeId,
            long connectionId,
            String origin,
            GitLabConfig config,
            String webhookUrl,
            String token,
            boolean verify,
            int groupRefusal) {
        long groupId = config.gitlabGroupId();
        String marker = config.webhookOwnershipMarker();
        boolean current = marker != null
                && config.gitlabWebhookId() == null
                && ProviderResourceAdapter.fingerprint(webhookUrl + RESOURCE_QUERY + marker)
                        .equals(config.webhookOwnershipHash());
        Set<Long> gone = new HashSet<>();
        if (current && verify) {
            String url = webhookUrl + RESOURCE_QUERY + marker;
            for (GitLabProjectHook hook : config.projectHooks()) {
                Optional<WebhookInfo> live = client.getProjectWebhook(scopeId, hook.projectId(), hook.hookId());
                if (live.isEmpty() || !url.equals(live.get().url())) {
                    gone.add(hook.projectId());
                } else if (live.get().isDisabled()) {
                    // GitLab keeps a disabled hook listed under the same URL, so its replacement needs a new marker.
                    current = false;
                }
            }
        }
        if (!current) {
            // The first hook GitLab still has names the key the stored hooks were registered under.
            for (GitLabProjectHook hook : config.projectHooks()) {
                Optional<WebhookInfo> live = client.getProjectWebhook(scopeId, hook.projectId(), hook.hookId());
                if (live.isEmpty()) continue;
                Optional<String> storedKey = ownKeyId(stripQuery(live.get().url()), connectionId);
                if (storedKey.isPresent() && !routeCredential.isAccepted(storedKey.get())) {
                    return WebhookSetupResult.skipped(WebhookSetupResult.Reason.ROUTING_KEY_UNKNOWN);
                }
                break;
            }
        }
        if (!current
                && (config.gitlabWebhookId() != null || !config.projectHooks().isEmpty())) {
            releaseAll(scopeId, connectionId, config, origin);
        }
        if (!current) marker = UUID.randomUUID().toString();
        String url = webhookUrl + RESOURCE_QUERY + Objects.requireNonNull(marker);
        GitLabConfig stored = current ? config : config.withoutWebhooks();

        Set<Long> monitored = monitors.monitoredNativeIds(scopeId);
        Set<Long> released = stored.projectHooks().stream()
                .map(GitLabProjectHook::projectId)
                .filter(project -> !monitored.contains(project) || gone.contains(project))
                .collect(Collectors.toSet());
        if (!released.isEmpty()) {
            registrations.releaseHooks(
                    scopeId,
                    connectionId,
                    projectHookResources(stored, origin, released),
                    cfg -> ((GitLabConfig) cfg).withoutProjectHooks(released));
        }

        Set<Long> hooked = stored.projectHooks().stream()
                .map(GitLabProjectHook::projectId)
                .filter(project -> !released.contains(project))
                .collect(Collectors.toSet());
        int refusals = 0;
        int lastRefusal = groupRefusal;
        for (long projectId : monitored.stream().sorted().toList()) {
            if (hooked.contains(projectId)) continue;
            try {
                registerProjectHook(client, scopeId, connectionId, origin, groupId, projectId, url, token, marker);
                hooked.add(projectId);
            } catch (WebClientResponseException e) {
                if (!GitLabWebhookClient.isPermissionOrNotFoundError(e.getStatusCode())) throw e;
                refusals++;
                lastRefusal = e.getStatusCode().value();
                log.atWarn()
                        .addKeyValue("event.name", "integration.webhook.registration.failed")
                        .addKeyValue("integration.kind", IntegrationKind.GITLAB)
                        .addKeyValue("workspace.id", scopeId)
                        .addKeyValue("http.response.status_code", lastRefusal)
                        .log("GitLab refused a project hook");
            }
        }
        if (refusals == 0) {
            log.info(
                    "Project hooks registered: workspaceId={}, groupId={}, projects={}",
                    scopeId,
                    groupId,
                    hooked.size());
            return WebhookSetupResult.projectHooks(groupId);
        }
        return WebhookSetupResult.failed(
                hooked.isEmpty()
                        ? WebhookSetupResult.Reason.HOOKS_REFUSED
                        : WebhookSetupResult.Reason.PROJECT_HOOKS_INCOMPLETE,
                lastRefusal);
    }

    /**
     * Registers or adopts the hook of one project. The listing comes first, so a project whose hooks GitLab refuses
     * leaves no registration marker behind.
     */
    private void registerProjectHook(
            GitLabWebhookClient client,
            Long scopeId,
            long connectionId,
            String origin,
            long groupId,
            long projectId,
            String url,
            String token,
            String marker) {
        List<WebhookInfo> matching = matching(client.listProjectWebhooks(scopeId, projectId), url);
        String ownershipHash = ProviderResourceAdapter.fingerprint(url);
        UUID registration = registrations.beginRegistration(
                scopeId,
                connectionId,
                new Resource(
                        IntegrationKind.GITLAB,
                        origin,
                        ResourceType.REGISTRATION,
                        ProviderResourceAdapter.gitLabProjectParent(groupId, projectId),
                        marker,
                        ownershipHash));
        if (matching.isEmpty()) {
            client.registerProjectWebhook(scopeId, projectId, hookConfig(url, token));
            matching = matching(client.listProjectWebhooks(scopeId, projectId), url);
            if (matching.isEmpty()) {
                throw new IllegalStateException("Registered webhook is not listed on the project");
            }
        }
        long hookId = matching.getFirst().id();
        if (!registrations.completeRegistration(scopeId, connectionId, registration, cfg -> {
            if (!(cfg instanceof GitLabConfig gitlab)) throw new IllegalStateException("Expected GitLab config");
            return gitlab.withProjectHook(projectId, hookId, ownershipHash, marker);
        })) {
            throw new ObjectOptimisticLockingFailureException(GitLabConfig.class, connectionId);
        }
    }

    /** Captures the removal of the group hook and every project hook, and forgets them. */
    private void releaseAll(Long scopeId, long connectionId, GitLabConfig config, String origin) {
        List<Resource> hooks = config.gitlabWebhookId() != null
                ? List.of(new Resource(
                        IntegrationKind.GITLAB,
                        origin,
                        ResourceType.GROUP_HOOK,
                        config.gitlabGroupId().toString(),
                        config.gitlabWebhookId().toString(),
                        config.webhookOwnershipHash()))
                : projectHookResources(
                        config,
                        origin,
                        config.projectHooks().stream()
                                .map(GitLabProjectHook::projectId)
                                .collect(Collectors.toSet()));
        registrations.releaseHooks(scopeId, connectionId, hooks, cfg -> ((GitLabConfig) cfg).withoutWebhooks());
    }

    private static List<Resource> projectHookResources(GitLabConfig config, String origin, Set<Long> projects) {
        return config.projectHooks().stream()
                .filter(hook -> projects.contains(hook.projectId()))
                .map(hook -> new Resource(
                        IntegrationKind.GITLAB,
                        origin,
                        ResourceType.PROJECT_HOOK,
                        ProviderResourceAdapter.gitLabProjectParent(config.gitlabGroupId(), hook.projectId()),
                        Long.toString(hook.hookId()),
                        config.webhookOwnershipHash()))
                .toList();
    }

    /**
     * Records whether GitLab delivers to this connection. Only a refusal of every hook raises the problem, so a
     * transient error never claims that GitLab cannot deliver.
     */
    private void reportAvailability(
            Connection connection, GitLabConfig config, Long scopeId, WebhookSetupResult result) {
        // A registered hook clears the record as it is stored. The record, not the notice, stops each sync from
        // running the setup again: another problem can hold the notice.
        if (result.reason() == WebhookSetupResult.Reason.HOOKS_REFUSED && config.webhooksRefusedAt() == null) {
            settings.update(
                    scopeId, IntegrationKind.GITLAB, cfg -> ((GitLabConfig) cfg).withWebhooksRefusedAt(Instant.now()));
        }
        // The connection read before the provider calls only spares a write; the attention service decides under lock.
        Problem shown = connection.getAttentionProblem();
        long connectionId = Objects.requireNonNull(connection.getId());
        boolean delivers = result.registered() || result.reason() == WebhookSetupResult.Reason.PROJECT_HOOKS_INCOMPLETE;
        if (delivers && shown == Problem.WEBHOOK_UNAVAILABLE) {
            attention.reportUnlessOther(connectionId, scopeId, Problem.WEBHOOK_UNAVAILABLE, true);
        } else if (result.reason() == WebhookSetupResult.Reason.HOOKS_REFUSED && shown == null) {
            attention.reportUnlessOther(connectionId, scopeId, Problem.WEBHOOK_UNAVAILABLE, false);
        }
    }

    private static String stripQuery(String url) {
        int query = url.indexOf('?');
        return query < 0 ? url : url.substring(0, query);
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

    /**
     * The lowest id among the hooks with exactly {@code webhookUrl}, after creating one when there is none. Any other
     * hook with that URL stays at GitLab.
     */
    private long adoptOrRegister(
            GitLabWebhookClient client, Long scopeId, long groupId, String webhookUrl, Supplier<WebhookConfig> config) {
        List<WebhookInfo> matching = matching(client.listGroupWebhooks(scopeId, groupId), webhookUrl);
        if (matching.isEmpty()) {
            client.registerGroupWebhook(scopeId, groupId, config.get());
            matching = matching(client.listGroupWebhooks(scopeId, groupId), webhookUrl);
            if (matching.isEmpty()) {
                throw new IllegalStateException("Registered webhook is not listed on the group");
            }
        }
        WebhookInfo kept = matching.getFirst();
        return kept.id();
    }

    private static List<WebhookInfo> matching(List<WebhookInfo> hooks, String webhookUrl) {
        return hooks.stream()
                .filter(hook -> webhookUrl.equals(hook.url()))
                .sorted(Comparator.comparingLong(WebhookInfo::id))
                .toList();
    }

    /** The key id in {@code url} when it is one of this connection's own hooks. */
    private Optional<String> ownKeyId(String url, long connectionId) {
        String prefix = connectionWebhookUrl(connectionId);
        if (!url.startsWith(prefix)) {
            return Optional.empty();
        }
        String[] segments = url.substring(prefix.length()).split("/", -1);
        return segments.length == 2 ? Optional.of(segments[0]) : Optional.empty();
    }

    /** Whether {@code url} is exactly the hook URL of {@code route} under a key this server accepts. */
    private boolean namesRoute(String url, GitLabRouteCredential.Route route) {
        return ownKeyId(url, route.connectionId())
                .flatMap(keyId -> routeCredential
                        .acceptedRouteId(keyId, route)
                        .map(routeId -> connectionWebhookUrl(route.connectionId()) + keyId + "/" + routeId))
                .filter(url::equals)
                .isPresent();
    }

    private String connectionWebhookUrl(long connectionId) {
        return publicApiUrls
                .originUri(GitLabConnectionWebhookController.PATH_PREFIX + "{connectionId}/", connectionId)
                .toString();
    }

    private record Registration(long connectionId, GitLabConfig config) {}

    private @Nullable Registration activeRegistration(long workspaceId) {
        var connection = connectionService
                .findActive(workspaceId, IntegrationKind.GITLAB)
                .orElse(null);
        Long id = connection == null ? null : connection.getId();
        if (connection == null || id == null || !(connection.getConfig() instanceof GitLabConfig config)) return null;
        return new Registration(id, config);
    }

    private void checkDeliveries(GitLabWebhookClient client, long workspaceId, long connectionId) {
        var registration = activeRegistration(workspaceId);
        if (registration == null || registration.connectionId() != connectionId) return;
        var config = registration.config();

        List<Delivery> observations = config.gitlabWebhookId() != null
                ? List.of(client.latestDelivery(
                        workspaceId, HookParent.GROUP, config.gitlabGroupId(), config.gitlabWebhookId()))
                : config.projectHooks().stream()
                        .map(hook ->
                                client.latestDelivery(workspaceId, HookParent.PROJECT, hook.projectId(), hook.hookId()))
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
                    current -> config.equals(current) ? config.withWebhookFailure(failure) : current);
        }
    }

    /**
     * Periodic health check for GitLab webhooks.
     * <p>
     * GitLab auto-disables webhooks after 40 consecutive failures. This scheduled
     * method verifies that registered webhooks still exist and re-registers them
     * if they were deleted or disabled externally.
     * <p>
     * Runs two minutes after start, so a hook from a 1.0 release candidate records its ownership before an admin
     * can disconnect its workspace, and then every 6 hours. Non-fatal: errors are logged but don't affect other
     * operations.
     */
    @Scheduled(initialDelayString = "PT2M", fixedDelayString = "PT6H")
    @SchedulerLock(name = "gitlab-webhook-health", lockAtMostFor = "PT30M", lockAtLeastFor = "PT5M")
    public void checkWebhookHealth() {
        var client = webhookClientProvider.getIfAvailable();
        if (client == null || !routeCredential.isConfigured()) {
            return;
        }

        record GitLabHealthCandidate(
                SourceAccount workspace,
                long connectionId,
                Long groupId,
                @Nullable Long webhookId,
                @Nullable String ownershipHash) {}

        List<GitLabHealthCandidate> gitLabWorkspaces = accounts.activeSourceAccounts().stream()
                .map(ws -> {
                    var registration = activeRegistration(ws.id());
                    if (registration == null) return null;
                    var cfg = registration.config();
                    if (cfg.gitlabWebhookId() == null
                            && cfg.projectHooks().isEmpty()
                            && cfg.webhooksRefusedAt() == null) return null;
                    return new GitLabHealthCandidate(
                            ws,
                            registration.connectionId(),
                            cfg.gitlabGroupId(),
                            cfg.gitlabWebhookId(),
                            cfg.webhookOwnershipHash());
                })
                .filter(Objects::nonNull)
                .toList();

        if (gitLabWorkspaces.isEmpty()) return;

        int checked = 0, reregistered = 0;
        for (GitLabHealthCandidate candidate : gitLabWorkspaces) {
            SourceAccount workspace = candidate.workspace();
            long workspaceId = workspace.id();
            if (candidate.webhookId() == null) {
                // Project hooks are read back one by one, and a refused connection asks GitLab again.
                try {
                    WebhookSetupResult result = registerWebhook(workspace, true);
                    checked++;
                    if (result.registered() || result.reason() == WebhookSetupResult.Reason.PROJECT_HOOKS_INCOMPLETE) {
                        checkDeliveries(client, workspaceId, candidate.connectionId());
                    }
                    if (!result.registered()) {
                        log.warn(
                                "GitLab webhook health check: workspaceId={}, reason={}", workspaceId, result.reason());
                    }
                } catch (Exception e) {
                    log.debug("Webhook health check failed: workspaceId={}", workspaceId, e);
                }
                continue;
            }
            try {
                Optional<WebhookInfo> existing = client.getGroupWebhook(
                        workspaceId, candidate.groupId(), Objects.requireNonNull(candidate.webhookId()));
                checked++;

                boolean missing = existing.isEmpty();
                boolean disabled = existing.isPresent() && existing.get().isDisabled();
                boolean own = existing.isPresent()
                        && existing.get().url().startsWith(connectionWebhookUrl(candidate.connectionId()));
                if (own && !disabled && candidate.ownershipHash() != null) {
                    if (candidate
                            .ownershipHash()
                            .equals(ProviderResourceAdapter.fingerprint(
                                    existing.orElseThrow().url()))) {
                        checkDeliveries(client, workspaceId, candidate.connectionId());
                    }
                    continue;
                }

                if (own && !disabled) {
                    // A hook from an early 1.0 release candidate. registerWebhook records its ownership if it has the
                    // exact URL of this route. It leaves a hook under a key this server does not know alone, and
                    // registers a new one for any other URL.
                    WebhookSetupResult result = registerWebhook(workspace);
                    if (result.registered()) {
                        checkDeliveries(client, workspaceId, candidate.connectionId());
                    } else {
                        log.warn(
                                "Could not record webhook ownership: workspaceId={}, reason={}",
                                workspaceId,
                                result.reason());
                    }
                    continue;
                }

                if (!missing && !own) {
                    // The stored id names a hook that does not post to this connection's route, such as one on the
                    // removed shared endpoint: it delivers nothing Hephaestus accepts. registerWebhook adopts or
                    // creates the connection's own hook and leaves the foreign one alone.
                    log.warn(
                            "Webhook is not the connection's own, re-registering: workspaceId={}, webhookId={}",
                            workspaceId,
                            candidate.webhookId());
                } else if (disabled) {
                    // Registration captures the old target before creating a distinct ownership marker.
                    log.warn(
                            "Webhook auto-disabled (alert_status=disabled), re-registering: workspaceId={}, webhookId={}",
                            workspaceId,
                            candidate.webhookId());
                } else {
                    log.warn(
                            "Webhook missing, re-registering: workspaceId={}, webhookId={}",
                            workspaceId,
                            candidate.webhookId());
                }

                WebhookSetupResult result = registerWebhook(workspace);
                if (result.registered()) {
                    reregistered++;
                    log.info("Re-registered webhook: workspaceId={}, newWebhookId={}", workspaceId, result.webhookId());
                } else if (result.status() == WebhookSetupResult.Status.SKIPPED) {
                    log.warn("Failed to re-register webhook: workspaceId={}, reason={}", workspaceId, result.reason());
                }
            } catch (Exception e) {
                log.debug("Webhook health check failed: workspaceId={}", workspaceId, e);
            }
        }

        if (reregistered > 0) {
            log.info("Webhook health check: checked={}, reregistered={}", checked, reregistered);
        }
    }
}

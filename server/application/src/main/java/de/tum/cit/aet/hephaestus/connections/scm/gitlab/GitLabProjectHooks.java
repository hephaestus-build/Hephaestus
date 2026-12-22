package de.tum.cit.aet.hephaestus.connections.scm.gitlab;

import de.tum.cit.aet.hephaestus.accounts.identity.spi.IntegrationKind;
import de.tum.cit.aet.hephaestus.connections.api.HookSet;
import de.tum.cit.aet.hephaestus.connections.api.HookSet.Hook;
import de.tum.cit.aet.hephaestus.connections.provider.ProviderResourceAdapter;
import de.tum.cit.aet.hephaestus.connections.provider.ProviderResourceAdapter.Resource;
import de.tum.cit.aet.hephaestus.connections.repair.ProviderResourceRegistrations;
import de.tum.cit.aet.hephaestus.connections.scm.gitlab.GitLabHookAddresses.Draft;
import de.tum.cit.aet.hephaestus.connections.scm.gitlab.GitLabHookAddresses.HookState;
import de.tum.cit.aet.hephaestus.connections.scm.gitlab.connect.GitLabConfig;
import de.tum.cit.aet.hephaestus.workspaces.spi.RepositoryMonitorSources;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.UUID;
import java.util.function.Predicate;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;
import org.springframework.orm.ObjectOptimisticLockingFailureException;
import org.springframework.web.reactive.function.client.WebClientResponseException;

/** Keeps one hook on each monitored project of a group whose own hook GitLab refuses. */
@Component
class GitLabProjectHooks {
    private static final Logger log = LoggerFactory.getLogger(GitLabProjectHooks.class);

    private final GitLabHookAddresses addresses;
    private final GitLabHookCreation creation;
    private final ProviderResourceRegistrations registrations;
    private final RepositoryMonitorSources monitors;

    GitLabProjectHooks(
            GitLabHookAddresses addresses,
            GitLabHookCreation creation,
            ProviderResourceRegistrations registrations,
            RepositoryMonitorSources monitors) {
        this.addresses = addresses;
        this.creation = creation;
        this.registrations = registrations;
        this.monitors = monitors;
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
    WebhookSetupResult reconcile(
            GitLabWebhookClient client, GitLabHookTarget target, HookSet read, boolean verify, int groupRefusal) {
        long scopeId = target.workspaceId();
        Map<Long, HookState> states = new HashMap<>();
        for (Hook hook : read.projectHooks()) {
            HookState state = projectHookState(client, target, read, hook, verify);
            // One such hook stops the whole set, before the first creation or release.
            Optional<WebhookSetupResult> left = state.leftAlone();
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
                stored = registerProjectHook(
                        client, target, stored, addresses.draft(target, registration, projectId), projectId);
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
            GitLabWebhookClient client, GitLabHookTarget target, HookSet set, Hook hook, boolean verify) {
        if (!verify
                && ProviderResourceAdapter.fingerprint(addresses.expectedUrl(target, set, hook))
                        .equals(hook.ownershipHash())) {
            return HookState.CURRENT;
        }
        try {
            return addresses.state(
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

    /**
     * Registers the hook of one project, in place of the one that the project has. The listing comes first, so a
     * project whose hooks GitLab refuses leaves no registration behind.
     *
     * @return {@code read} with the hook
     */
    private HookSet registerProjectHook(
            GitLabWebhookClient client, GitLabHookTarget target, HookSet read, Draft draft, long projectId) {
        client.listProjectWebhooks(target.workspaceId(), projectId);
        UUID repair = creation.begin(target, read, draft);
        Hook created = createProjectHook(client, target, repair, draft, projectId);
        if (!registrations.completeRegistration(
                target.workspaceId(),
                target.connectionId(),
                repair,
                GitLabHookCreation.resource(target, created),
                held -> held.withProjectHook(draft.registration(), created))) {
            throw new ObjectOptimisticLockingFailureException(GitLabConfig.class, target.connectionId());
        }
        return read.withProjectHook(draft.registration(), created);
    }

    private Hook createProjectHook(
            GitLabWebhookClient client, GitLabHookTarget target, UUID repair, Draft draft, long projectId) {
        long scopeId = target.workspaceId();
        return creation.create(
                target,
                repair,
                draft,
                config -> client.registerProjectWebhook(scopeId, projectId, config),
                () -> client.listProjectWebhooks(scopeId, projectId));
    }

    /**
     * Replaces a stored group hook with one hook on each monitored project. The new set is adopted in one transaction
     * after every hook of it exists. Until then the group hook stays in use. It also stays when a creation fails, when
     * GitLab refuses only some of the projects, or when no project is monitored; new hooks are then removed. A stored
     * group hook can serve every project: GitLab also answers 404 for a hook that it only hides.
     */
    private WebhookSetupResult replaceGroupHook(
            GitLabWebhookClient client,
            GitLabHookTarget target,
            HookSet stored,
            List<Long> monitored,
            int groupRefusal) {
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
                Draft draft = addresses.draft(target, registration, projectId);
                UUID repair = creation.begin(target, stored, draft);
                try {
                    Hook hook = createProjectHook(client, target, repair, draft, projectId);
                    created.put(repair, GitLabHookCreation.resource(target, hook));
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

    private static WebhookSetupResult projectHooksResult(
            GitLabHookTarget target, int hooked, int refusals, int lastRefusal) {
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
    private static int refusal(GitLabHookTarget target, WebClientResponseException e) {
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

    /** Captures the removal of hooks that a failed replacement created. One that fails here is left to discovery. */
    private void discard(GitLabHookTarget target, Map<UUID, Resource> created) {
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
    private HookSet releaseUnmonitored(GitLabHookTarget target, HookSet read, List<Long> monitored) {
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
}

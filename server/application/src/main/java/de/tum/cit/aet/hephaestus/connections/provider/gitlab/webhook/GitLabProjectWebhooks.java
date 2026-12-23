package de.tum.cit.aet.hephaestus.connections.provider.gitlab.webhook;

import de.tum.cit.aet.hephaestus.accounts.identity.spi.IntegrationKind;
import de.tum.cit.aet.hephaestus.connections.connection.ProviderResourceRegistrations;
import de.tum.cit.aet.hephaestus.connections.provider.ProviderResourceAdapter;
import de.tum.cit.aet.hephaestus.connections.provider.ProviderResourceAdapter.Resource;
import de.tum.cit.aet.hephaestus.connections.provider.WebhookSet;
import de.tum.cit.aet.hephaestus.connections.provider.WebhookSet.Hook;
import de.tum.cit.aet.hephaestus.connections.provider.gitlab.GitLabWebhookRegistrationResult;
import de.tum.cit.aet.hephaestus.connections.provider.gitlab.connection.GitLabConfig;
import de.tum.cit.aet.hephaestus.connections.provider.gitlab.webhook.GitLabWebhookAddresses.Draft;
import de.tum.cit.aet.hephaestus.connections.provider.gitlab.webhook.GitLabWebhookAddresses.HookState;
import de.tum.cit.aet.hephaestus.workspaces.spi.RepositoryMonitorSources;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.function.Predicate;
import java.util.stream.Collectors;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.orm.ObjectOptimisticLockingFailureException;
import org.springframework.stereotype.Component;
import org.springframework.web.reactive.function.client.WebClientResponseException;

/** Keeps one webhook on each monitored project of a group whose own webhook GitLab refuses. */
@Component
class GitLabProjectWebhooks {
    private static final Logger log = LoggerFactory.getLogger(GitLabProjectWebhooks.class);

    private final GitLabWebhookAddresses addresses;
    private final GitLabWebhookCreation creation;
    private final ProviderResourceRegistrations registrations;
    private final RepositoryMonitorSources monitors;

    /** What GitLab refused when it was last asked, for each connection. */
    private final Map<Long, Refusals> refusals = new ConcurrentHashMap<>();

    /** @param projectIds the projects without a webhook. Empty when GitLab refused the group webhook and none was monitored. */
    private record Refusals(long credentialsGeneration, Set<Long> projectIds) {}

    GitLabProjectWebhooks(
            GitLabWebhookAddresses addresses,
            GitLabWebhookCreation creation,
            ProviderResourceRegistrations registrations,
            RepositoryMonitorSources monitors) {
        this.addresses = addresses;
        this.creation = creation;
        this.registrations = registrations;
        this.monitors = monitors;
    }

    /**
     * Whether the connection stores no webhook at all, a monitored project has none, or a stored one belongs to a project
     * that is no longer monitored. A stored group webhook serves every project. What GitLab refused under this credential
     * is not missing. The refusals are in memory, so after a restart, and on another server, GitLab answers once more.
     *
     * @param reported the projects that the connection reports without a webhook. The report changes when one of them is no
     *     longer monitored
     */
    boolean areMissing(
            long workspaceId, long connectionId, long credentialsGeneration, WebhookSet stored, Set<Long> reported) {
        Set<Long> monitored = monitors.monitoredNativeIds(workspaceId);
        if (!monitored.containsAll(reported)) return true;
        if (stored.single().isPresent()) return false;
        Set<Long> hooked = stored.projectHooks().stream()
                .map(hook -> Objects.requireNonNull(hook.projectId()))
                .collect(Collectors.toSet());
        if (!monitored.containsAll(hooked)) return true;
        Refusals known = refusals.get(connectionId);
        if (known == null || known.credentialsGeneration() != credentialsGeneration) {
            return hooked.isEmpty() || !hooked.containsAll(monitored);
        }
        return monitored.stream()
                .anyMatch(project ->
                        !hooked.contains(project) && !known.projectIds().contains(project));
    }

    /** Remembers that GitLab refused the group webhook of a connection without any webhook. */
    void rememberRefusal(long workspaceId, long connectionId, long credentialsGeneration) {
        refusals.put(connectionId, new Refusals(credentialsGeneration, monitors.monitoredNativeIds(workspaceId)));
    }

    /**
     * Keeps one webhook on each monitored project. A webhook of a project that is no longer monitored is released, and a
     * monitored project without a current webhook gets one. A project whose webhooks GitLab refuses keeps the webhook that it
     * has and is retried later. {@link #replaceGroupHook} replaces a stored group webhook.
     *
     * <p>{@code read} holds the webhooks as this reconcile read them. Each step passes on what it stored, so the next one
     * starts only if no other writer changed the webhooks.
     *
     * @param verify       whether to read back a webhook whose stored URL is already the current one. After a refusal,
     *                     the stored webhooks can be ones that GitLab lost, so every reconcile reads them back.
     * @param groupRefusal the status that refused group webhooks, or 0 when the group already uses project webhooks
     */
    GitLabWebhookRegistrationResult reconcile(
            GitLabWebhookClient client, GitLabWebhookTarget target, WebhookSet read, boolean verify, int groupRefusal) {
        long scopeId = target.workspaceId();
        Map<Long, HookState> states = new HashMap<>();
        for (Hook hook : read.projectHooks()) {
            HookState state = projectHookState(client, target, read, hook, verify);
            // One such webhook stops the whole set, before the first creation or release.
            Optional<GitLabWebhookRegistrationResult> left = state.leftAlone();
            if (left.isPresent()) return left.get();
            states.put(Objects.requireNonNull(hook.projectId()), state);
        }

        List<Long> monitored =
                monitors.monitoredNativeIds(scopeId).stream().sorted().toList();
        WebhookSet stored = releaseUnmonitored(target, read, monitored);
        if (stored.target() == WebhookSet.Target.GROUP) {
            return replaceGroupHook(client, target, stored, monitored, groupRefusal);
        }

        UUID registration = Objects.requireNonNullElseGet(stored.registration(), UUID::randomUUID);
        int hooked = 0;
        Set<Long> refused = new HashSet<>();
        Set<Long> withoutHook = new HashSet<>();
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
                lastRefusal = refusal(target, projectId, e);
                refused.add(projectId);
                if (state == HookState.OUTDATED) hooked++;
                else withoutHook.add(projectId);
            }
        }
        refusals.put(target.connectionId(), new Refusals(target.credentialsGeneration(), refused));
        if (refused.isEmpty()) return registered(target, hooked);
        return hooked == 0
                ? GitLabWebhookRegistrationResult.failed(
                        GitLabWebhookRegistrationResult.Reason.HOOKS_REFUSED, lastRefusal)
                : GitLabWebhookRegistrationResult.incomplete(lastRefusal, withoutHook);
    }

    /** A project whose webhooks GitLab does not show has no webhook that this connection can rely on. */
    private HookState projectHookState(
            GitLabWebhookClient client, GitLabWebhookTarget target, WebhookSet set, Hook hook, boolean verify) {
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
     * Registers the webhook of one project, in place of the one that the project has. The listing comes first, so a
     * project whose webhooks GitLab refuses leaves no registration behind.
     *
     * @return {@code read} with the webhook
     */
    private WebhookSet registerProjectHook(
            GitLabWebhookClient client, GitLabWebhookTarget target, WebhookSet read, Draft draft, long projectId) {
        client.listProjectWebhooks(target.workspaceId(), projectId);
        UUID operation = creation.begin(target, read, draft);
        Hook created = createProjectHook(client, target, operation, draft, projectId);
        if (!registrations.completeRegistration(
                target.workspaceId(),
                target.connectionId(),
                operation,
                GitLabWebhookCreation.resource(target, created),
                held -> held.withProjectHook(draft.registration(), created))) {
            throw new ObjectOptimisticLockingFailureException(GitLabConfig.class, target.connectionId());
        }
        return read.withProjectHook(draft.registration(), created);
    }

    private Hook createProjectHook(
            GitLabWebhookClient client, GitLabWebhookTarget target, UUID operation, Draft draft, long projectId) {
        long scopeId = target.workspaceId();
        return creation.create(
                target,
                operation,
                draft,
                config -> client.registerProjectWebhook(scopeId, projectId, config),
                () -> client.listProjectWebhooks(scopeId, projectId));
    }

    /**
     * Replaces a stored group webhook with one webhook on each monitored project. The new set is adopted in one transaction
     * after every webhook of it exists. Until then the group webhook stays in use. It also stays when a creation fails, when
     * GitLab refuses only some of the projects, or when no project is monitored; new webhooks are then removed. A stored
     * group webhook can serve every project: GitLab also answers 404 for a webhook that it only hides.
     */
    private GitLabWebhookRegistrationResult replaceGroupHook(
            GitLabWebhookClient client,
            GitLabWebhookTarget target,
            WebhookSet stored,
            List<Long> monitored,
            int groupRefusal) {
        long scopeId = target.workspaceId();
        List<Long> accepting = new ArrayList<>();
        boolean refused = false;
        int lastRefusal = groupRefusal;
        // GitLab answers for every project before the first webhook is created.
        for (long projectId : monitored) {
            try {
                client.listProjectWebhooks(scopeId, projectId);
                accepting.add(projectId);
            } catch (WebClientResponseException e) {
                lastRefusal = refusal(target, projectId, e);
                refused = true;
            }
        }
        if (!accepting.isEmpty() && refused)
            return GitLabWebhookRegistrationResult.failed(
                    GitLabWebhookRegistrationResult.Reason.GROUP_HOOK_KEPT, lastRefusal);

        UUID registration = UUID.randomUUID();
        Map<UUID, Resource> created = new LinkedHashMap<>();
        List<Hook> projectHooks = new ArrayList<>();
        try {
            for (long projectId : accepting) {
                Draft draft = addresses.draft(target, registration, projectId);
                UUID operation = creation.begin(target, stored, draft);
                try {
                    Hook hook = createProjectHook(client, target, operation, draft, projectId);
                    created.put(operation, GitLabWebhookCreation.resource(target, hook));
                    projectHooks.add(hook);
                } catch (WebClientResponseException e) {
                    lastRefusal = refusal(target, projectId, e);
                    refused = true;
                }
                if (refused && !created.isEmpty()) {
                    discard(target, created);
                    return GitLabWebhookRegistrationResult.failed(
                            GitLabWebhookRegistrationResult.Reason.GROUP_HOOK_KEPT, lastRefusal);
                }
            }
            if (created.isEmpty())
                return GitLabWebhookRegistrationResult.failed(
                        GitLabWebhookRegistrationResult.Reason.HOOKS_REFUSED, lastRefusal);
            if (!registrations.completeRegistrations(
                    scopeId,
                    target.connectionId(),
                    created,
                    ignored -> WebhookSet.projects(registration, projectHooks))) {
                return GitLabWebhookRegistrationResult.skipped(GitLabWebhookRegistrationResult.Reason.SUPERSEDED);
            }
        } catch (RuntimeException failure) {
            discard(target, created);
            throw failure;
        }
        return registered(target, created.size());
    }

    private static GitLabWebhookRegistrationResult registered(GitLabWebhookTarget target, int hooked) {
        log.info(
                "Project webhooks registered: workspaceId={}, groupId={}, projects={}",
                target.workspaceId(),
                target.groupId(),
                hooked);
        return GitLabWebhookRegistrationResult.projectHooks(target.groupId());
    }

    /** The status with which GitLab refused the webhooks of one project; any other failure is thrown again. */
    private static int refusal(GitLabWebhookTarget target, long projectId, WebClientResponseException e) {
        if (!GitLabWebhookClient.isLastingRefusal(e.getStatusCode())) throw e;
        int status = e.getStatusCode().value();
        log.atWarn()
                .addKeyValue("event.name", "integration.webhook.registration.failed")
                .addKeyValue("integration.kind", IntegrationKind.GITLAB)
                .addKeyValue("workspace.id", target.workspaceId())
                .addKeyValue("gitlab.project.id", projectId)
                .addKeyValue("http.response.status_code", status)
                .log("GitLab refused a project webhook");
        return status;
    }

    /** Captures the removal of webhooks that a failed replacement created. One that fails here is left to discovery. */
    private void discard(GitLabWebhookTarget target, Map<UUID, Resource> created) {
        created.forEach((registration, hook) -> {
            try {
                registrations.discardRegistration(target.workspaceId(), target.connectionId(), registration, hook);
            } catch (RuntimeException e) {
                log.warn(
                        "Could not discard a new project webhook: workspaceId={}, failure={}",
                        target.workspaceId(),
                        e.getClass().getSimpleName());
            }
        });
    }

    /**
     * Captures the removal of the webhook of each project that is no longer monitored, and forgets it. A group webhook is
     * never one of them: only its replacement or a disconnect releases it.
     */
    private WebhookSet releaseUnmonitored(GitLabWebhookTarget target, WebhookSet read, List<Long> monitored) {
        Predicate<Hook> released = hook -> hook.projectId() != null && !monitored.contains(hook.projectId());
        WebhookSet kept = read.without(released);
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

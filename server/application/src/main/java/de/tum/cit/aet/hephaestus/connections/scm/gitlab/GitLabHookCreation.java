package de.tum.cit.aet.hephaestus.connections.scm.gitlab;

import de.tum.cit.aet.hephaestus.accounts.identity.spi.IntegrationKind;
import de.tum.cit.aet.hephaestus.connections.api.HookSet;
import de.tum.cit.aet.hephaestus.connections.api.HookSet.Hook;
import de.tum.cit.aet.hephaestus.connections.egress.ProviderChangesQuery;
import de.tum.cit.aet.hephaestus.connections.provider.ProviderResourceAdapter.Resource;
import de.tum.cit.aet.hephaestus.connections.provider.ProviderResourceAdapter.ResourceType;
import de.tum.cit.aet.hephaestus.connections.repair.ProviderResourceRegistrations;
import de.tum.cit.aet.hephaestus.connections.scm.gitlab.GitLabHookAddresses.Draft;
import de.tum.cit.aet.hephaestus.connections.scm.gitlab.GitLabWebhookClient.WebhookConfig;
import de.tum.cit.aet.hephaestus.connections.scm.gitlab.GitLabWebhookClient.WebhookInfo;
import java.util.Comparator;
import java.util.List;
import java.util.UUID;
import java.util.function.Consumer;
import java.util.function.Supplier;
import org.jspecify.annotations.Nullable;
import org.springframework.stereotype.Component;
import org.springframework.web.reactive.function.client.WebClientResponseException;

/** Creates one hook at GitLab. The intent is recorded first, so a hook of an unknown outcome is found and removed. */
@Component
class GitLabHookCreation {
    private final ProviderResourceRegistrations registrations;
    private final ProviderChangesQuery providerChanges;

    GitLabHookCreation(ProviderResourceRegistrations registrations, ProviderChangesQuery providerChanges) {
        this.registrations = registrations;
        this.providerChanges = providerChanges;
    }

    /** Whether this server may change something at a provider now. {@link #begin} asks again, under the locks. */
    boolean isAllowed() {
        return providerChanges.providerChangesAllowed();
    }

    /**
     * Records the intent to create one hook, if the connection still holds the hooks of {@code read}. The lease of a
     * reconcile can end before the reconcile does, so another one can have changed them without a new generation.
     */
    UUID begin(GitLabHookTarget target, HookSet read, Draft draft) {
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
     * Sends the creation of a registered hook and finds the new hook in {@code listing}. A request that was never sent
     * or that GitLab refused created nothing, so its registration is cancelled. After any other failure, such as a
     * timeout answer, a hook can exist, and the registration stays open for discovery.
     */
    Hook create(
            GitLabHookTarget target,
            UUID registration,
            Draft draft,
            Consumer<WebhookConfig> request,
            Supplier<List<WebhookInfo>> listing) {
        try {
            request.accept(hookConfig(draft.url(), draft.token()));
        } catch (GitLabWebhookClient.NotSentException notSent) {
            registrations.cancelRegistration(target.workspaceId(), target.connectionId(), registration);
            throw notSent;
        } catch (WebClientResponseException answer) {
            if (GitLabWebhookClient.isRefusal(answer.getStatusCode())) {
                registrations.cancelRegistration(target.workspaceId(), target.connectionId(), registration);
            }
            throw answer;
        }
        return draft.created(listedHook(listing.get(), draft.url()));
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

    static Resource resource(GitLabHookTarget target, Hook hook) {
        return new Resource(
                IntegrationKind.GITLAB,
                target.origin(),
                hook.projectId() == null ? ResourceType.GROUP_HOOK : ResourceType.PROJECT_HOOK,
                parentId(target, hook.projectId()),
                hook.nativeId(),
                hook.ownershipHash());
    }

    private static String parentId(GitLabHookTarget target, @Nullable Long projectId) {
        return projectId == null
                ? Long.toString(target.groupId())
                : GitLabHeldResources.projectParent(target.groupId(), projectId);
    }
}

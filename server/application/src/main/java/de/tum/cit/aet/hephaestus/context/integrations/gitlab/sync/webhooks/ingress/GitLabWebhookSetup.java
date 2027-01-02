package de.tum.cit.aet.hephaestus.context.integrations.gitlab.sync.webhooks.ingress;

import de.tum.cit.aet.hephaestus.accounts.identities.spi.IntegrationKind;
import de.tum.cit.aet.hephaestus.context.connections.integrations.ProviderReply;
import de.tum.cit.aet.hephaestus.context.connections.integrations.ProviderResource;
import de.tum.cit.aet.hephaestus.context.connections.integrations.WebhookSet;
import de.tum.cit.aet.hephaestus.context.connections.integrations.WebhookSet.Hook;
import de.tum.cit.aet.hephaestus.context.connections.integrations.WebhookSet.Target;
import de.tum.cit.aet.hephaestus.context.connections.integrations.WebhookSetup;
import de.tum.cit.aet.hephaestus.context.integrations.gitlab.connections.client.GitLabConnectionMetricNames;
import de.tum.cit.aet.hephaestus.context.integrations.gitlab.connections.client.GitLabWebhookClient;
import de.tum.cit.aet.hephaestus.context.integrations.gitlab.connections.client.GitLabWebhookClient.Delivery;
import de.tum.cit.aet.hephaestus.context.integrations.gitlab.connections.client.GitLabWebhookClient.HookParent;
import de.tum.cit.aet.hephaestus.context.integrations.gitlab.connections.client.GitLabWebhookClient.WebhookConfig;
import de.tum.cit.aet.hephaestus.context.integrations.gitlab.connections.client.GitLabWebhookClient.WebhookInfo;
import de.tum.cit.aet.hephaestus.context.integrations.gitlab.connections.connection.GitLabConfig;
import de.tum.cit.aet.hephaestus.context.integrations.gitlab.sync.webhooks.ingress.GitLabWebhookAddresses.HookState;
import io.micrometer.core.instrument.Counter;
import io.micrometer.core.instrument.MeterRegistry;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.EnumSet;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import org.jspecify.annotations.Nullable;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.http.HttpStatusCode;
import org.springframework.stereotype.Component;
import org.springframework.web.reactive.function.client.WebClientResponseException;

/**
 * The webhook of a GitLab group, or one webhook on each monitored project when GitLab refuses webhooks of the group.
 *
 * <p>The URL of a webhook names the connection, the key and the signed route, and its token is the deterministic
 * {@link GitLabWebhookSecretToken} for that route. A stored webhook can thus be compared with what GitLab reports.
 * GitLab disables a webhook after 40 failures in a row.
 */
@Component
@ConditionalOnProperty(name = "hephaestus.integration.gitlab.enabled", havingValue = "true")
public class GitLabWebhookSetup implements WebhookSetup {
    private static final Logger log = LoggerFactory.getLogger(GitLabWebhookSetup.class);

    private final GitLabWebhookClient client;
    private final GitLabWebhookAddresses addresses;
    private final Counter deliveryFailures;

    public GitLabWebhookSetup(GitLabWebhookClient client, GitLabWebhookAddresses addresses, MeterRegistry meters) {
        this.client = client;
        this.addresses = addresses;
        deliveryFailures = Counter.builder(GitLabConnectionMetricNames.WEBHOOK_DELIVERY_FAILURES)
                .description("GitLab connection checks that found a failed webhook delivery")
                .register(meters);
    }

    @Override
    public IntegrationKind kind() {
        return IntegrationKind.GITLAB;
    }

    @Override
    public boolean isConfigured() {
        return addresses.isConfigured();
    }

    @Override
    public boolean isCurrent(Binding binding, Hook webhook) {
        return GitLabWebhookTarget.of(binding)
                .filter(target -> isCurrent(target, binding.stored(), webhook))
                .isPresent();
    }

    private boolean isCurrent(GitLabWebhookTarget target, WebhookSet stored, Hook webhook) {
        return ProviderResource.fingerprint(addresses.expectedUrl(target, stored, webhook))
                .equals(webhook.ownershipHash());
    }

    @Override
    public Plan plan(Binding binding, boolean readBack) {
        GitLabWebhookTarget target = GitLabWebhookTarget.of(binding).orElse(null);
        if (target == null) return new Plan.Keep(Reason.NOT_USABLE);
        WebhookSet stored = binding.stored();
        List<Long> monitored = binding.monitoredProjects().stream().sorted().toList();
        try {
            // GitLab refused the webhook of this group before. Only a new token asks again: inPlaceOfProjectWebhooks.
            if (!stored.projectHooks().isEmpty()) return projectWebhooks(target, stored, monitored, readBack);
            Hook group = stored.single().orElse(null);
            // A stored group webhook that still exists stays in use, whatever the listing answers.
            Optional<WebhookInfo> live = group == null
                    ? Optional.empty()
                    : client.getGroupWebhook(
                            target.workspaceId(),
                            target.connectionId(),
                            target.groupId(),
                            Long.parseLong(group.nativeId()));
            if (live.isPresent() || !refusesGroupWebhooks(target)) return groupWebhook(target, stored, live);
            return group == null
                    ? projectWebhooks(target, stored, monitored, readBack)
                    : inPlaceOfTheGroupWebhook(target, monitored);
        } catch (WebClientResponseException failure) {
            logFailure(target, null, failure.getStatusCode());
            return new Plan.Keep(Reason.NO_ANSWER);
        }
    }

    /** A project webhook that another server can use stops the replacement, as it stops {@link #plan}. */
    @Override
    public Optional<Plan.Change> inPlaceOfProjectWebhooks(Binding binding) {
        GitLabWebhookTarget target = GitLabWebhookTarget.of(binding).orElse(null);
        if (target == null || refusesGroupWebhooks(target)) return Optional.empty();
        if (!(projectWebhooks(target, binding.stored(), List.of(), true) instanceof Plan.Change projects)) {
            return Optional.empty();
        }
        UUID registration = UUID.randomUUID();
        return Optional.of(new Plan.Change(
                registration,
                Target.GROUP,
                List.of(addresses.draft(target, registration, null)),
                projects.delivering(),
                Set.of(),
                Map.of()));
    }

    /**
     * Whether GitLab refuses to list the webhooks of the group. Community Edition has no such API (404), and an
     * unlicensed instance or a token without the Owner role is refused (403). Project webhooks need only the Maintainer
     * role, in every tier.
     */
    private boolean refusesGroupWebhooks(GitLabWebhookTarget target) {
        try {
            client.listGroupWebhooks(target.workspaceId(), target.connectionId(), target.groupId());
            return false;
        } catch (WebClientResponseException e) {
            int status = e.getStatusCode().value();
            if (status == 403 || status == 404) return true;
            throw e;
        }
    }

    private Plan groupWebhook(GitLabWebhookTarget target, WebhookSet set, Optional<WebhookInfo> live) {
        WebhookSet stored = set;
        Hook group = stored.single().orElse(null);
        Set<UUID> delivering = Set.of();
        Map<UUID, String> ownership = Map.of();
        if (group != null) {
            // A group webhook registered by a 1.0 release candidate records no ownership. If it posts to exactly the
            // route that a release candidate gave this connection, the URL that GitLab reports is its ownership. At any
            // other URL it stays unowned, because someone may have changed it. Remove this with the rc-to-1.0 cutover
            // code (#4559).
            if (live.isPresent()
                    && group.ownershipHash() == null
                    && addresses.isReleaseCandidateHook(
                            target, stored, group, live.get().url())) {
                ownership = Map.of(
                        group.id(), ProviderResource.fingerprint(live.get().url()));
                stored = stored.withOwnership(group.id(), Objects.requireNonNull(ownership.get(group.id())));
                group = stored.single().orElseThrow();
            }
            HookState state = addresses.state(target, stored, group, live);
            Optional<Plan.Keep> left = state.leftAlone();
            if (left.isPresent()) return left.get();
            if (state != HookState.BROKEN) delivering = Set.of(group.id());
            if (state == HookState.CURRENT) {
                return new Plan.Change(
                        Objects.requireNonNull(stored.registration()),
                        Target.GROUP,
                        List.of(),
                        delivering,
                        Set.of(),
                        ownership);
            }
        }
        UUID registration = UUID.randomUUID();
        return new Plan.Change(
                registration,
                Target.GROUP,
                List.of(addresses.draft(target, registration, null)),
                delivering,
                Set.of(),
                ownership);
    }

    /** One webhook on each monitored project. One such webhook that another server can use stops the whole set. */
    private Plan projectWebhooks(
            GitLabWebhookTarget target, WebhookSet stored, List<Long> monitored, boolean readBack) {
        Set<Long> current = new HashSet<>();
        Set<UUID> delivering = new HashSet<>();
        for (Hook webhook : stored.projectHooks()) {
            HookState state = projectState(target, stored, webhook, readBack);
            Optional<Plan.Keep> left = state.leftAlone();
            if (left.isPresent()) return left.get();
            long projectId = Objects.requireNonNull(webhook.projectId());
            if (state == HookState.CURRENT) current.add(projectId);
            if (state != HookState.BROKEN) delivering.add(webhook.id());
        }
        UUID registration = Objects.requireNonNullElseGet(stored.registration(), UUID::randomUUID);
        return new Plan.Change(
                registration,
                Target.PROJECT,
                monitored.stream()
                        .filter(projectId -> !current.contains(projectId))
                        .map(projectId -> addresses.draft(target, registration, projectId))
                        .toList(),
                delivering,
                Set.of(),
                Map.of());
    }

    /** A project whose webhooks GitLab does not show has no webhook that this connection can rely on. */
    private HookState projectState(GitLabWebhookTarget target, WebhookSet stored, Hook webhook, boolean readBack) {
        if (!readBack && isCurrent(target, stored, webhook)) return HookState.CURRENT;
        try {
            return addresses.state(
                    target,
                    stored,
                    webhook,
                    client.getProjectWebhook(
                            target.workspaceId(),
                            target.connectionId(),
                            Objects.requireNonNull(webhook.projectId()),
                            Long.parseLong(webhook.nativeId())));
        } catch (WebClientResponseException e) {
            if (!GitLabWebhookClient.isPermissionOrNotFoundError(e.getStatusCode())) throw e;
            return HookState.BROKEN;
        }
    }

    /**
     * One webhook on each monitored project, in place of the group webhook that GitLab no longer shows. GitLab also
     * answers 404 for a webhook that it only hides, so the stored one can still serve every project. It thus stays while
     * GitLab refuses some of the projects, and GitLab answers for each of them before the first creation.
     */
    private Plan inPlaceOfTheGroupWebhook(GitLabWebhookTarget target, List<Long> monitored) {
        List<Long> accepting = new ArrayList<>();
        Set<Long> refused = new HashSet<>();
        for (long projectId : monitored) {
            try {
                client.listProjectWebhooks(target.workspaceId(), target.connectionId(), projectId);
                accepting.add(projectId);
            } catch (WebClientResponseException e) {
                if (!GitLabWebhookClient.isLastingRefusal(e.getStatusCode())) throw e;
                logFailure(target, projectId, e.getStatusCode());
                refused.add(projectId);
            }
        }
        if (accepting.isEmpty()) return new Plan.Keep(Reason.REFUSED);
        UUID registration = UUID.randomUUID();
        return new Plan.Change(
                registration,
                Target.PROJECT,
                refused.isEmpty()
                        ? accepting.stream()
                                .map(projectId -> addresses.draft(target, registration, projectId))
                                .toList()
                        : List.of(),
                Set.of(),
                refused,
                Map.of());
    }

    @Override
    public Creation create(Binding binding, NewWebhook webhook) {
        GitLabWebhookTarget target = GitLabWebhookTarget.of(binding).orElseThrow();
        long workspaceId = target.workspaceId();
        Long projectId = webhook.projectId();
        WebhookConfig config = webhookConfig(webhook);
        try {
            if (projectId == null)
                client.registerGroupWebhook(workspaceId, target.connectionId(), target.groupId(), config);
            else client.registerProjectWebhook(workspaceId, target.connectionId(), projectId, config);
        } catch (GitLabWebhookClient.NotSentException | ProviderReply.ThrottleException notCreated) {
            return new Creation.NotCreated(false);
        } catch (WebClientResponseException e) {
            logFailure(target, projectId, e.getStatusCode());
            return GitLabWebhookClient.isRefusal(e.getStatusCode())
                    ? new Creation.NotCreated(GitLabWebhookClient.isLastingRefusal(e.getStatusCode()))
                    : new Creation.Unknown();
        }
        List<WebhookInfo> listed = projectId == null
                ? client.listGroupWebhooks(workspaceId, target.connectionId(), target.groupId())
                : client.listProjectWebhooks(workspaceId, target.connectionId(), projectId);
        return listed.stream()
                .filter(found -> webhook.url().equals(found.url()))
                .min(Comparator.comparingLong(WebhookInfo::id))
                .<Creation>map(found -> new Creation.Created(Long.toString(found.id())))
                .orElseGet(Creation.Unknown::new);
    }

    private static WebhookConfig webhookConfig(NewWebhook webhook) {
        return new WebhookConfig(
                webhook.url(),
                webhook.secret(),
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

    @Override
    public Optional<Deliveries> readDeliveries(Binding binding) {
        long workspaceId = binding.ref().workspaceId();
        long groupId = ((GitLabConfig) binding.config()).gitlabGroupId();
        List<Delivery> last = binding.stored().hooks().stream()
                .map(webhook -> webhook.projectId() == null
                        ? client.latestDelivery(
                                workspaceId,
                                binding.ref().connectionId(),
                                HookParent.GROUP,
                                groupId,
                                Long.parseLong(webhook.nativeId()))
                        : client.latestDelivery(
                                workspaceId,
                                binding.ref().connectionId(),
                                HookParent.PROJECT,
                                webhook.projectId(),
                                Long.parseLong(webhook.nativeId())))
                .toList();
        var failures = EnumSet.of(Delivery.CONNECTION_ERROR, Delivery.HTTP_ERROR);
        failures.retainAll(last);
        if (!failures.isEmpty()) {
            deliveryFailures.increment();
            log.atWarn()
                    .addKeyValue("event.name", "integration.webhook.delivery.failed")
                    .addKeyValue("workspace.id", workspaceId)
                    .addKeyValue("reason", failures)
                    .log("GitLab reported a failed webhook delivery");
        }
        return Optional.of(new Deliveries(
                failures.contains(Delivery.CONNECTION_ERROR),
                failures.contains(Delivery.HTTP_ERROR),
                !last.contains(Delivery.UNKNOWN)));
    }

    /** The answer itself is not logged, because it can echo the webhook secret or private request data. */
    private static void logFailure(GitLabWebhookTarget target, @Nullable Long projectId, HttpStatusCode status) {
        var event = log.atWarn()
                .addKeyValue("event.name", "integration.webhook.registration.failed")
                .addKeyValue("integration.kind", IntegrationKind.GITLAB)
                .addKeyValue("workspace.id", target.workspaceId())
                .addKeyValue("http.response.status_code", status.value());
        if (projectId == null) event.log("GitLab webhook registration failed");
        else event.addKeyValue("gitlab.project.id", projectId).log("GitLab refused a project webhook");
    }
}

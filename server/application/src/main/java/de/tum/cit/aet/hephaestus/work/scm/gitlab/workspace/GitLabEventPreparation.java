package de.tum.cit.aet.hephaestus.work.scm.gitlab.workspace;

import de.tum.cit.aet.hephaestus.accounts.identity.spi.IdentityProviderLookup;
import de.tum.cit.aet.hephaestus.accounts.identity.spi.IdentityProviderType;
import de.tum.cit.aet.hephaestus.accounts.identity.spi.IntegrationKind;
import de.tum.cit.aet.hephaestus.connections.connection.ActiveConnection.GroupFacts;
import de.tum.cit.aet.hephaestus.connections.connection.ActiveConnections;
import de.tum.cit.aet.hephaestus.connections.contract.Event;
import de.tum.cit.aet.hephaestus.connections.contract.EventConnections;
import de.tum.cit.aet.hephaestus.connections.contract.EventHandler.Answer;
import de.tum.cit.aet.hephaestus.connections.contract.EventSteps;
import de.tum.cit.aet.hephaestus.connections.provider.gitlab.GitLabCalls;
import de.tum.cit.aet.hephaestus.work.scm.domain.repository.Repository;
import de.tum.cit.aet.hephaestus.work.scm.domain.repository.RepositoryRepository;
import de.tum.cit.aet.hephaestus.work.scm.gitlab.common.GitLabUserLookup;
import de.tum.cit.aet.hephaestus.work.scm.gitlab.common.graphql.GitLabDescendantGroupResponse;
import de.tum.cit.aet.hephaestus.work.scm.gitlab.common.graphql.GitLabGroupMemberResponse;
import de.tum.cit.aet.hephaestus.work.scm.gitlab.team.GitLabTeamSyncService;
import de.tum.cit.aet.hephaestus.work.scm.gitlab.user.GitLabUserService;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.function.Supplier;
import org.jspecify.annotations.Nullable;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.stereotype.Component;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import org.springframework.transaction.support.TransactionTemplate;
import tools.jackson.core.JacksonException;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

/** Reads the GitLab facts required by the handler of a proved delivery. */
@Component
@ConditionalOnProperty(name = "hephaestus.integration.gitlab.enabled", havingValue = "true", matchIfMissing = false)
public class GitLabEventPreparation {

    private static final Logger log = LoggerFactory.getLogger(GitLabEventPreparation.class);
    private static final ScopedValue<Delivery> CURRENT = ScopedValue.newInstance();

    /**
     * The connection a delivery was admitted for, the GitLab instance it is on and the group its webhook covers. {@code
     * proof} is what the receiver proved about the webhook, so each write can check that its authority still holds.
     */
    public record AdmittedRoute(
            long connectionId,
            long workspaceId,
            long providerId,
            long groupId,
            String groupPath,
            Event.Connection proof) {

        /** Whether {@code path} is the connected group or lies inside it. GitLab paths compare case-insensitively. */
        public boolean contains(@Nullable String path) {
            if (path == null || path.isBlank()) {
                return false;
            }
            String candidate = path.toLowerCase(Locale.ROOT);
            String group = groupPath.toLowerCase(Locale.ROOT);
            return candidate.equals(group) || candidate.startsWith(group + "/");
        }
    }

    /**
     * What GitLab reports about one user's membership of the group a member event names: one entry per relation GitLab
     * counts, none when the user is not a member. For the connected group itself inherited access counts, as it does in
     * GitLab; for a subgroup only direct membership does, as in the team sync.
     */
    public record ReportedMembership(long groupId, List<GitLabGroupMemberResponse> members) {}

    /** What GitLab reported for the delivery being handled, read before its handler ran. */
    record Delivery(
            AdmittedRoute route,
            GitLabProjectAdmission.ConnectionRead read,
            Map<Long, GitLabUserLookup> users,
            @Nullable ReportedMembership membership,
            @Nullable GitLabDescendantGroupResponse group,
            GitLabProjectAdmission.@Nullable ProjectRead project) {}

    private final GitLabRouteHold routeHold;
    private final EventConnections eventConnections;
    private final ActiveConnections sources;

    private final IdentityProviderLookup identityProviders;
    private final RepositoryRepository repositoryRepository;
    private final GitLabTeamSyncService teamSyncService;
    private final GitLabUserService userService;
    private final GitLabCalls gitLabInstance;
    private final ObjectMapper objectMapper;
    private final TransactionTemplate transaction;
    private final GitLabProjectAdmission projectAdmission;
    private final GitLabRouteWrites routeWrites;

    public GitLabEventPreparation(
            GitLabRouteHold routeHold,
            EventConnections eventConnections,
            ActiveConnections sources,
            IdentityProviderLookup identityProviders,
            RepositoryRepository repositoryRepository,
            GitLabTeamSyncService teamSyncService,
            GitLabUserService userService,
            GitLabCalls gitLabInstance,
            ObjectMapper objectMapper,
            PlatformTransactionManager transactionManager,
            GitLabProjectAdmission projectAdmission,
            GitLabRouteWrites routeWrites) {
        this.routeHold = routeHold;
        this.eventConnections = eventConnections;
        this.sources = sources;

        this.identityProviders = identityProviders;
        this.repositoryRepository = repositoryRepository;
        this.teamSyncService = teamSyncService;
        this.userService = userService;
        this.gitLabInstance = gitLabInstance;
        this.objectMapper = objectMapper;
        this.transaction = new TransactionTemplate(transactionManager);
        this.projectAdmission = projectAdmission;
        this.routeWrites = routeWrites;
    }

    private static Optional<Delivery> prepared() {
        return CURRENT.isBound() ? Optional.of(CURRENT.get()) : Optional.empty();
    }

    /** The route of the GitLab facts available to this handler. */
    public static Optional<AdmittedRoute> current() {
        return prepared().map(Delivery::route);
    }

    /** The profile GitLab reported for user {@code nativeId} named by the delivery being handled on this thread. */
    public static Optional<GitLabUserLookup> reportedUser(long nativeId) {
        return prepared().map(delivery -> delivery.users().get(nativeId));
    }

    /** The membership GitLab reported for the member event being handled on this thread. */
    public static Optional<ReportedMembership> reportedMembership() {
        return prepared().map(Delivery::membership);
    }

    /** The group GitLab reported for the subgroup event being handled on this thread, when it still reports one. */
    public static Optional<GitLabDescendantGroupResponse> reportedGroup() {
        return prepared().map(Delivery::group);
    }

    /** The connection that read GitLab for the delivery being handled on this thread. */
    static GitLabProjectAdmission.@Nullable ConnectionRead currentRead() {
        return prepared().map(Delivery::read).orElse(null);
    }

    /** The project that GitLab confirmed, when the event names one. */
    static GitLabProjectAdmission.@Nullable ProjectRead currentProject() {
        return prepared().map(Delivery::project).orElse(null);
    }

    /** Reads provider facts before handing the delivery to its handler. */
    public Answer prepare(Event event, EventSteps attempt, Supplier<Answer> handling) {
        if (TransactionSynchronizationManager.isActualTransactionActive()) {
            throw new IllegalStateException("GitLab event preparation cannot run in a transaction");
        }
        long workspaceId = Objects.requireNonNull(event.workspaceId());
        var proof = Objects.requireNonNull(event.connection());
        AdmittedRoute known = transaction.execute(status -> resolve(workspaceId, proof));
        if (known == null) return new Answer.Skipped();
        JsonNode payload;
        try {
            payload = objectMapper.readTree(event.content());
        } catch (JacksonException failure) {
            Throwable root = failure;
            for (int depth = 0; depth < 16 && root.getCause() != null; depth++) {
                root = Objects.requireNonNull(root.getCause());
            }
            return new Answer.Unreadable(root.getClass().getName());
        }
        // The hook covers only projects of the group. One outside the stored path means that the group can have
        // another.
        AdmittedRoute route =
                namesProjectOutside(known, payload) && teamSyncService.refreshGroupPath(known.workspaceId())
                        ? transaction.execute(status -> resolve(workspaceId, proof))
                        : known;
        if (route == null) {
            return new Answer.Skipped();
        }
        var read = projectAdmission
                .captureConnection(route.workspaceId(), route.providerId())
                .orElse(null);
        if (read == null || read.connectionId() != route.connectionId()) {
            return new Answer.Skipped();
        }
        Delivery delivery = report(route, payload, read, attempt);
        if (delivery == null) {
            // A replaced token also leaves nothing to handle, and the new one may report it.
            transaction.executeWithoutResult(status -> routeWrites.holdActive(route, read));
            return new Answer.Skipped();
        }
        return withDelivery(delivery, handling);
    }

    private static boolean namesProjectOutside(AdmittedRoute route, JsonNode payload) {
        String path = text(payload.path("project"), "path_with_namespace");
        if (path == null) path = text(payload, "path_with_namespace");
        return path != null && !route.contains(path);
    }

    /** What GitLab reports for the delivery, or {@code null} when that leaves nothing to handle. */
    private @Nullable Delivery report(
            AdmittedRoute route, JsonNode payload, GitLabProjectAdmission.ConnectionRead read, EventSteps attempt) {
        Supplier<Optional<String>> presentGroupPath = () -> teamSyncService
                .fetchGroup(route.workspaceId(), route.groupId())
                .map(GitLabDescendantGroupResponse::fullPath);
        if (!routeWrites.admitProject(route, payload, read, presentGroupPath, attempt)) return null;
        Long projectId = number(payload.path("project"), "id");
        if (projectId == null) projectId = number(payload, "project_id");
        String projectPath = text(payload.path("project"), "path_with_namespace");
        var repository = projectId != null
                ? repositoryRepository.findByNativeIdAndProviderId(projectId, route.providerId())
                : projectPath != null
                        ? repositoryRepository.findByNameWithOwnerAndProviderId(projectPath, route.providerId())
                        : Optional.<Repository>empty();
        var projectRead = repository
                .flatMap(stored -> projectAdmission.capture(read, stored))
                .orElse(null);
        if ((projectId != null || projectPath != null) && projectRead == null) return null;
        String eventName = text(payload, "event_name");
        ReportedMembership membership = null;
        if (eventName != null && eventName.startsWith("user_") && eventName.endsWith("_group")) {
            membership = reportMembership(route, payload);
            if (membership == null) {
                return null;
            }
        }
        GitLabDescendantGroupResponse group = null;
        Long groupId = number(payload, "group_id");
        if (eventName != null && eventName.startsWith("subgroup_") && groupId != null) {
            group = teamSyncService.fetchGroup(route.workspaceId(), groupId).orElse(null);
        }
        Map<Long, GitLabUserLookup> users = userService.fetchCanonicalUsers(route.workspaceId(), userIds(payload));
        return new Delivery(route, read, users, membership, group, projectRead);
    }

    static <T extends @Nullable Object> T withDelivery(Delivery delivery, Supplier<T> handling) {
        return ScopedValue.where(CURRENT, delivery).call(handling::get);
    }

    private @Nullable AdmittedRoute resolve(long workspaceId, Event.Connection proof) {
        if (!eventConnections.holds(proof)) return null;
        var source = sources.findActive(workspaceId, IntegrationKind.GITLAB).orElseThrow();
        long groupId = GroupFacts.groupOf(source).orElseThrow();
        long provider = identityProviders
                .findId(IdentityProviderType.GITLAB, gitLabInstance.defaultServerUrl())
                .orElseThrow(() -> new IllegalStateException("GitLab identity provider is not provisioned"));
        return new AdmittedRoute(
                source.connectionId(),
                workspaceId,
                provider,
                groupId,
                Objects.requireNonNull(routeHold.workspace(workspaceId).getAccountLogin()),
                proof);
    }

    /**
     * The membership GitLab reports for the user and group a member event names, or {@code null} when GitLab reports no
     * such group inside the connected one, which says nothing about the membership.
     */
    private @Nullable ReportedMembership reportMembership(AdmittedRoute route, JsonNode payload) {
        Long groupId = number(payload, "group_id");
        Long userId = number(payload, "user_id");
        if (groupId == null || userId == null) {
            return null;
        }
        String groupPath;
        boolean connectedGroup = groupId == route.groupId();
        if (connectedGroup) {
            groupPath = route.groupPath();
        } else {
            GitLabDescendantGroupResponse group =
                    teamSyncService.fetchGroup(route.workspaceId(), groupId).orElse(null);
            if (group == null || !route.contains(group.fullPath())) {
                log.info("Skipped GitLab member event: reason=groupNotReported, groupId={}", groupId);
                return null;
            }
            groupPath = group.fullPath();
        }
        return teamSyncService
                .fetchMembership(route.workspaceId(), groupPath, groupId, userId, connectedGroup)
                .map(members -> new ReportedMembership(groupId, members))
                .orElse(null);
    }

    /**
     * The users whose profiles a handler may store from this payload. An item or note names its own author, who for an
     * edit is not the user who acted (#6206).
     */
    private static List<Long> userIds(JsonNode payload) {
        List<Long> ids = new ArrayList<>();
        addId(ids, payload.path("user"), "id");
        addId(ids, payload, "user_id");
        for (String item : List.of("object_attributes", "issue", "merge_request")) {
            addId(ids, payload.path(item), "author_id");
        }
        for (String list : List.of("assignees", "reviewers")) {
            payload.path(list).forEach(user -> addId(ids, user, "id"));
        }
        return ids.stream().distinct().toList();
    }

    private static void addId(List<Long> ids, JsonNode node, String field) {
        Long id = number(node, field);
        if (id != null) {
            ids.add(id);
        }
    }

    static @Nullable String text(JsonNode node, String field) {
        JsonNode value = node.path(field);
        return value.isString() && !value.asString().isBlank() ? value.asString() : null;
    }

    static @Nullable Long number(JsonNode node, String field) {
        JsonNode value = node.path(field);
        return value.isIntegralNumber() && value.canConvertToLong() ? value.asLong() : null;
    }
}

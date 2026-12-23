package de.tum.cit.aet.hephaestus.work.scm.gitlab.workspace;

import de.tum.cit.aet.hephaestus.accounts.identity.spi.IdentityProviderLookup;
import de.tum.cit.aet.hephaestus.accounts.identity.spi.IdentityProviderType;
import de.tum.cit.aet.hephaestus.connections.connection.WebhookDeliveryAuthority;
import de.tum.cit.aet.hephaestus.connections.connection.WebhookDeliveryAuthority.Proof;
import de.tum.cit.aet.hephaestus.connections.inbox.EventAttempt;
import de.tum.cit.aet.hephaestus.connections.inbox.PayloadParsingException;
import de.tum.cit.aet.hephaestus.connections.inbox.ProviderEvent;
import de.tum.cit.aet.hephaestus.connections.inbox.ProviderEventInterceptor;
import de.tum.cit.aet.hephaestus.connections.inbox.UnprovenDeliveryException;
import de.tum.cit.aet.hephaestus.connections.provider.gitlab.GitLabInstance;
import de.tum.cit.aet.hephaestus.connections.provider.gitlab.GitLabWebhookRoute;
import de.tum.cit.aet.hephaestus.connections.provider.gitlab.webhook.GitLabSubjectKeyDeriver;
import de.tum.cit.aet.hephaestus.platform.security.ScmOrigin;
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
import org.springframework.transaction.support.TransactionTemplate;
import tools.jackson.core.JacksonException;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

/**
 * Admits a delivery a connection's own webhook authenticated, once it is durable: the connection must still be the active
 * GitLab connection of the workspace whose consumer received it, on the configured instance, and every claim the
 * receiver verified must still match it. The receiver admitted the webhook itself, so a webhook that was replaced since then
 * does not matter, but a disconnect does, even when the same connection was connected again. While the delivery is
 * handled, {@link #current()} names that route, so the GitLab handlers act for the signed connection instead of
 * inferring a workspace from the payload path.
 *
 * <p>The token proves which webhook sent a delivery, not what its body says: the group's owner can shape a body. So
 * before any handler runs, this asks GitLab, with the connection's own credential, for everything the body would make
 * Hephaestus write to rows other workspaces share: the project it names, the users it names, the membership a member
 * event changes and the subgroup a subgroup event names. Handlers write what GitLab reported, never the body's copy.
 * Those reads happen outside any transaction; every write happens in a transaction that first holds the connection's
 * lifecycle lock ({@link GitLabRouteWrites#holdActive}), so a disconnect either happens before and nothing is
 * written, or after.
 *
 * <p>A failed lookup, in the database or at GitLab, throws and the delivery is redelivered; a route, project or group
 * that does not match is acknowledged unhandled. A delivery that names no registration is held as a dead letter.
 */
@Component
@ConditionalOnProperty(name = "hephaestus.integration.gitlab.enabled", havingValue = "true", matchIfMissing = false)
public class GitLabEventInterceptor implements ProviderEventInterceptor {

    private static final Logger log = LoggerFactory.getLogger(GitLabEventInterceptor.class);
    private static final String SUBJECT_PREFIX = "gitlab." + GitLabSubjectKeyDeriver.CONNECTION_TOKEN + ".";
    private static final List<String> PROOF_HEADERS = List.of(
            ProviderEvent.ROUTE_REGISTRATION,
            ProviderEvent.ROUTE_HOOK,
            ProviderEvent.ROUTE_PROJECT_ID,
            ProviderEvent.ROUTE_LIFECYCLE);
    private static final ThreadLocal<@Nullable Delivery> CURRENT = new ThreadLocal<>();

    /**
     * The connection a delivery was admitted for, the GitLab instance it is on and the group its webhook covers. {@code
     * proof} is what the receiver proved about the webhook, so each write can check that its authority still holds.
     */
    public record AdmittedRoute(
            long connectionId, long workspaceId, long providerId, long groupId, String groupPath, Proof proof) {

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
    private final WebhookDeliveryAuthority hookAuthority;

    private final IdentityProviderLookup identityProviders;
    private final RepositoryRepository repositoryRepository;
    private final GitLabTeamSyncService teamSyncService;
    private final GitLabUserService userService;
    private final GitLabInstance gitLabInstance;
    private final ObjectMapper objectMapper;
    private final TransactionTemplate transaction;
    private final GitLabProjectAdmission projectAdmission;
    private final GitLabRouteWrites routeWrites;

    public GitLabEventInterceptor(
            GitLabRouteHold routeHold,
            WebhookDeliveryAuthority hookAuthority,
            IdentityProviderLookup identityProviders,
            RepositoryRepository repositoryRepository,
            GitLabTeamSyncService teamSyncService,
            GitLabUserService userService,
            GitLabInstance gitLabInstance,
            ObjectMapper objectMapper,
            PlatformTransactionManager transactionManager,
            GitLabProjectAdmission projectAdmission,
            GitLabRouteWrites routeWrites) {
        this.routeHold = routeHold;
        this.hookAuthority = hookAuthority;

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

    /** The route the delivery being handled on this thread was admitted for, when it came through one. */
    public static Optional<AdmittedRoute> current() {
        return Optional.ofNullable(CURRENT.get()).map(Delivery::route);
    }

    /** The profile GitLab reported for user {@code nativeId} named by the delivery being handled on this thread. */
    public static Optional<GitLabUserLookup> reportedUser(long nativeId) {
        return Optional.ofNullable(CURRENT.get())
                .map(delivery -> delivery.users().get(nativeId));
    }

    /** The membership GitLab reported for the member event being handled on this thread. */
    public static Optional<ReportedMembership> reportedMembership() {
        return Optional.ofNullable(CURRENT.get()).map(Delivery::membership);
    }

    /** The group GitLab reported for the subgroup event being handled on this thread, when it still reports one. */
    public static Optional<GitLabDescendantGroupResponse> reportedGroup() {
        return Optional.ofNullable(CURRENT.get()).map(Delivery::group);
    }

    /** The connection that read GitLab for the delivery being handled on this thread. */
    static GitLabProjectAdmission.@Nullable ConnectionRead currentRead() {
        Delivery delivery = CURRENT.get();
        return delivery == null ? null : delivery.read();
    }

    /** The project admission stored for the delivery being handled on this thread, when it names one. */
    static GitLabProjectAdmission.@Nullable ProjectRead currentProject() {
        Delivery delivery = CURRENT.get();
        return delivery == null ? null : delivery.project();
    }

    @Override
    public boolean owns(String subject) {
        return subject.startsWith(SUBJECT_PREFIX);
    }

    @Override
    public boolean admit(@Nullable Long scopeId, ProviderEvent event, Runnable handling, EventAttempt attempt) {
        if (PROOF_HEADERS.stream().allMatch(name -> event.header(name) == null)) {
            // An earlier version stored it without naming its registration. It can be from before a reconnect, so the
            // inbox holds it instead of handling or dropping it.
            throw new UnprovenDeliveryException();
        }
        GitLabWebhookRoute claims;
        Proof proof;
        try {
            // From the subject that the receiver published on and the headers that it wrote.
            claims = GitLabWebhookRoute.of(Long.parseLong(event.subject().split("\\.", -1)[2]), event);
            proof = new Proof(claims.registration(), lifecycle(event));
        } catch (RuntimeException malformed) {
            log.warn("Skipped GitLab delivery: reason=malformedRoute");
            return false;
        }
        AdmittedRoute known = transaction.execute(status -> resolve(claims, proof, scopeId));
        if (known == null) {
            return false;
        }
        JsonNode payload;
        try {
            payload = objectMapper.readTree(event.payload());
        } catch (JacksonException failure) {
            throw new PayloadParsingException("GitLab webhook payload cannot be parsed", failure);
        }
        if (!claims.covers(payload)) {
            log.warn("Skipped GitLab delivery: reason=projectMismatch, connectionId={}", known.connectionId());
            return false;
        }
        // The hook covers only projects of the group. One outside the stored path means that the group can have
        // another.
        AdmittedRoute route =
                namesProjectOutside(known, payload) && teamSyncService.refreshGroupPath(known.workspaceId())
                        ? transaction.execute(status -> resolve(claims, proof, scopeId))
                        : known;
        if (route == null) {
            return false;
        }
        var read = projectAdmission
                .captureConnection(route.workspaceId(), route.providerId())
                .orElse(null);
        if (read == null || read.connectionId() != route.connectionId()) {
            return false;
        }
        Delivery delivery = report(route, payload, read, attempt);
        if (delivery == null) {
            // A replaced token also leaves nothing to handle, and the new one may report it.
            transaction.executeWithoutResult(status -> routeWrites.holdActive(route, read));
            return false;
        }
        handleAdmitted(delivery, handling);
        return true;
    }

    private static boolean namesProjectOutside(AdmittedRoute route, JsonNode payload) {
        String path = text(payload.path("project"), "path_with_namespace");
        if (path == null) path = text(payload, "path_with_namespace");
        return path != null && !route.contains(path);
    }

    /** What GitLab reports for the delivery, or {@code null} when that leaves nothing to handle. */
    private @Nullable Delivery report(
            AdmittedRoute route, JsonNode payload, GitLabProjectAdmission.ConnectionRead read, EventAttempt attempt) {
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

    /**
     * Runs {@code handling} as the admitted {@code delivery}, with what GitLab reported for it. A handler
     * reads it through {@link #current()} and its siblings and writes nothing without it. {@link #admit} is the only
     * production caller; tests in this package call it to stand in for a delivery that admission confirmed.
     */
    static void handleAdmitted(Delivery delivery, Runnable handling) {
        CURRENT.set(delivery);
        try {
            handling.run();
        } finally {
            CURRENT.remove();
        }
    }

    private @Nullable AdmittedRoute resolve(GitLabWebhookRoute claims, Proof proof, @Nullable Long scopeId) {

        long connectionId = claims.connectionId();
        long workspaceId = claims.workspaceId();
        long groupId = claims.groupId();
        if (scopeId != null && scopeId != workspaceId) {
            log.warn("Skipped GitLab delivery: reason=workspaceMismatch, connectionId={}", connectionId);
            return null;
        }
        String mismatch = !ScmOrigin.of(gitLabInstance.defaultServerUrl()).equals(Optional.of(claims.providerOrigin()))
                ? "instanceMismatch"
                : routeHold.mismatch(workspaceId, connectionId, groupId);
        if (mismatch == null && !hookAuthority.holds(workspaceId, connectionId, proof)) {
            mismatch = "reconnected";
        }

        if (mismatch != null) {
            log.warn("Skipped GitLab delivery: reason={}, connectionId={}", mismatch, connectionId);
            return null;
        }
        Long provider = identityProviders
                .findId(IdentityProviderType.GITLAB, gitLabInstance.defaultServerUrl())
                .orElseThrow(() -> new IllegalStateException("GitLab identity provider is not provisioned"));
        return new AdmittedRoute(
                connectionId,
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

    private static long lifecycle(ProviderEvent event) {
        return Long.parseLong(Objects.requireNonNull(event.header(ProviderEvent.ROUTE_LIFECYCLE)));
    }
}

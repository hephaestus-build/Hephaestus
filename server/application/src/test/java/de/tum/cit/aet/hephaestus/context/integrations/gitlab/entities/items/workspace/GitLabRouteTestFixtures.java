package de.tum.cit.aet.hephaestus.context.integrations.gitlab.entities.items.workspace;

import de.tum.cit.aet.hephaestus.accounts.identities.spi.IntegrationKind;
import de.tum.cit.aet.hephaestus.context.connections.connection.ConnectionFencingToken;
import de.tum.cit.aet.hephaestus.context.connections.connection.ConnectionRepository;
import de.tum.cit.aet.hephaestus.context.connections.connection.ConnectionSettings;
import de.tum.cit.aet.hephaestus.context.integrations.gitlab.connections.connection.GitLabConfig;
import de.tum.cit.aet.hephaestus.context.integrations.gitlab.entities.items.common.GitLabUserLookup;
import de.tum.cit.aet.hephaestus.context.integrations.gitlab.entities.items.project.Project;
import de.tum.cit.aet.hephaestus.context.integrations.gitlab.sync.webhooks.ingress.GitLabProofFixture;
import de.tum.cit.aet.hephaestus.context.sync.inbox.ProviderEventProof;
import de.tum.cit.aet.hephaestus.organizations.workspaces.Workspace;
import de.tum.cit.aet.hephaestus.platform.tenancy.OrganizationJobs;
import de.tum.cit.aet.hephaestus.testconfig.WorkFixtures;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.function.Function;
import java.util.function.Supplier;
import org.jspecify.annotations.Nullable;
import org.springframework.transaction.support.TransactionTemplate;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

/**
 * Stands in for {@link GitLabEventPreparation#prepare}: runs a handler call as a delivery admitted on a connection's route.
 * GitLab handlers write nothing without one.
 */
public final class GitLabRouteTestFixtures {

    private GitLabRouteTestFixtures() {}

    /** Runs {@code handling} as a delivery admitted on {@code route}, with what GitLab reported for it. */
    public static void handle(
            GitLabEventPreparation.AdmittedRoute route,
            Map<Long, GitLabUserLookup> users,
            GitLabProjectAdmission.@Nullable ProjectRead project,
            Runnable handling) {
        var read = project == null ? unusedRead(route) : project.connection();
        GitLabEventPreparation.withDelivery(
                new GitLabEventPreparation.Delivery(route, read, users, null, null, project), () -> {
                    handling.run();
                    return null;
                });
    }

    /** For a handler call that stores nothing GitLab has to authorize. */
    private static GitLabProjectAdmission.ConnectionRead unusedRead(GitLabEventPreparation.AdmittedRoute route) {
        return new GitLabProjectAdmission.ConnectionRead(
                new ConnectionFencingToken(route.connectionId(), IntegrationKind.GITLAB, 0L, 0L),
                route.workspaceId(),
                route.serverId(),
                "https://gitlab.example",
                route.groupPath(),
                Map.of());
    }

    /** Runs a member handler with the membership GitLab reported during admission. */
    public static void handleMembership(
            GitLabEventPreparation.AdmittedRoute route,
            GitLabProjectAdmission.ConnectionRead read,
            Map<Long, GitLabUserLookup> users,
            GitLabEventPreparation.ReportedMembership membership,
            Runnable handling) {
        GitLabEventPreparation.withDelivery(
                new GitLabEventPreparation.Delivery(route, read, users, membership, null, null), () -> {
                    handling.run();
                    return null;
                });
    }

    /**
     * The profiles GitLab reports for the users a payload names, where admission reads them: {@code user},
     * {@code assignees} and {@code reviewers}. Each mirrors the payload's own profile.
     */
    public static Map<Long, GitLabUserLookup> reportedUsers(JsonNode payload, String serverUrl) {
        Map<Long, GitLabUserLookup> users = new LinkedHashMap<>();
        addUser(users, payload.path("user"), serverUrl);
        for (String list : List.of("assignees", "reviewers")) {
            payload.path(list).forEach(user -> addUser(users, user, serverUrl));
        }
        return users;
    }

    private static void addUser(Map<Long, GitLabUserLookup> users, JsonNode user, String serverUrl) {
        if (!user.path("id").isNumber() || !user.path("username").isString()) {
            return;
        }
        long id = user.path("id").asLong();
        String username = user.path("username").asString();
        users.put(
                id,
                new GitLabUserLookup(
                        "gid://gitlab/User/" + id,
                        username,
                        text(user, "name"),
                        text(user, "avatar_url"),
                        serverUrl + "/" + username,
                        text(user, "email"),
                        null));
    }

    private static @Nullable String text(JsonNode node, String field) {
        JsonNode value = node.path(field);
        return value.isString() ? value.asString() : null;
    }

    /**
     * Delivers handler calls for a GitLab workspace as its connection's route would, in an integration test: the route
     * names the workspace's active connection and group, the project read is what admission captures for the
     * project, and GitLab reports each user the event names with the event's own profile.
     */
    public static final class Deliveries {

        /** The group id a test connection is given when it has none. */
        public static final long GROUP_ID = 4242L;

        private final ConnectionRepository connections;
        private final ConnectionSettings settings;
        private final GitLabProjectAdmission admission;
        private final ObjectMapper objectMapper;
        private final TransactionTemplate transactions;
        private final List<ProviderEventProof> proofs;
        private final String serverUrl;

        public Deliveries(
                ConnectionRepository connections,
                ConnectionSettings settings,
                GitLabProjectAdmission admission,
                ObjectMapper objectMapper,
                TransactionTemplate transactions,
                String serverUrl,
                List<ProviderEventProof> proofs) {
            this.connections = connections;
            this.settings = settings;
            this.admission = admission;
            this.objectMapper = objectMapper;
            this.transactions = transactions;
            this.serverUrl = serverUrl;
            this.proofs = proofs;
        }

        /** Runs {@code handling} as the delivery of {@code event} for {@code project} on {@code workspace}'s route. */
        public void handle(Workspace workspace, Project project, Object event, Runnable handling) {
            call(workspace, project, event, () -> {
                handling.run();
                return null;
            });
        }

        /** {@link #handle} for a handler call with a result. */
        public <T> @Nullable T call(
                Workspace workspace, Project project, Object event, Supplier<@Nullable T> handling) {
            return call(
                    route(workspace, project.getServerId()), read -> admission.capture(read, project), event, handling);
        }

        private <T> @Nullable T call(
                GitLabEventPreparation.AdmittedRoute route,
                Function<GitLabProjectAdmission.ConnectionRead, Optional<GitLabProjectAdmission.ProjectRead>> capture,
                Object event,
                Supplier<@Nullable T> handling) {
            // The dispatch of a stored event binds the workspace that the event names.
            return OrganizationJobs.workspace(route.workspaceId())
                    .call(() -> callInWorkspace(route, capture, event, handling));
        }

        private <T> @Nullable T callInWorkspace(
                GitLabEventPreparation.AdmittedRoute route,
                Function<GitLabProjectAdmission.ConnectionRead, Optional<GitLabProjectAdmission.ProjectRead>> capture,
                Object event,
                Supplier<@Nullable T> handling) {
            var delivery = Objects.requireNonNull(transactions.execute(status -> {
                var read = admission
                        .captureConnection(route.workspaceId(), route.serverId())
                        .orElseGet(() -> unusedRead(route));
                var project = capture.apply(read).orElse(null);
                return new GitLabEventPreparation.Delivery(
                        route, read, reportedUsers(objectMapper.valueToTree(event), serverUrl), null, null, project);
            }));
            return GitLabEventPreparation.withDelivery(delivery, handling);
        }

        /** The route of {@code workspace}'s active GitLab connection, given a group id if it has none. */
        public GitLabEventPreparation.AdmittedRoute route(Workspace workspace, Project project) {
            return route(workspace, project.getServerId());
        }

        private GitLabEventPreparation.AdmittedRoute route(Workspace workspace, long serverId) {
            long workspaceId = Objects.requireNonNull(workspace.getId());
            var connection = WorkFixtures.inWorkspace(
                            workspaceId, () -> connections.findActive(workspaceId, IntegrationKind.GITLAB))
                    .orElseThrow();
            var config = (GitLabConfig) connection.getConfig();
            Long groupId = config.gitlabGroupId();
            if (groupId == null) {
                settings.update(
                        workspaceId,
                        IntegrationKind.GITLAB,
                        current -> ((GitLabConfig) current).withGitlabGroupId(GROUP_ID));
                groupId = GROUP_ID;
            }
            return new GitLabEventPreparation.AdmittedRoute(
                    Objects.requireNonNull(connection.getId()),
                    workspaceId,
                    serverId,
                    groupId,
                    Objects.requireNonNull(workspace.getAccountLogin()),
                    GitLabProofFixture.reference(
                            proofs,
                            serverUrl,
                            workspaceId,
                            connection.getId(),
                            groupId,
                            connection.getLifecycleGeneration()));
        }
    }
}

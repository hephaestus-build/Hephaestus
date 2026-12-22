package de.tum.cit.aet.hephaestus.work.conformance;

import de.tum.cit.aet.hephaestus.accounts.identity.IdentityProvider;
import de.tum.cit.aet.hephaestus.accounts.identity.IdentityProviderRepository;
import de.tum.cit.aet.hephaestus.accounts.identity.spi.IdentityProviderType;
import de.tum.cit.aet.hephaestus.accounts.identity.spi.IntegrationKind;
import de.tum.cit.aet.hephaestus.connections.api.HookSet;
import de.tum.cit.aet.hephaestus.connections.connection.Connection;
import de.tum.cit.aet.hephaestus.connections.connection.ConnectionHookFixtures;
import de.tum.cit.aet.hephaestus.connections.scm.gitlab.GitLabHookRoute;
import de.tum.cit.aet.hephaestus.connections.scm.gitlab.GitLabRouteCredential;
import de.tum.cit.aet.hephaestus.connections.scm.gitlab.connect.GitLabConfig;
import de.tum.cit.aet.hephaestus.testconfig.WorkspaceTestFixtures;
import de.tum.cit.aet.hephaestus.work.scm.domain.repository.RepositoryRepository;
import de.tum.cit.aet.hephaestus.workspaces.RepositoryToMonitorRepository;
import de.tum.cit.aet.hephaestus.workspaces.Workspace;
import de.tum.cit.aet.hephaestus.workspaces.scm.gitlab.common.GitLabProperties;
import java.util.Map;
import java.util.Objects;
import org.springframework.beans.factory.annotation.Autowired;

class GitLabInboundDeliveryIntegrationTest extends InboundDeliveryContract {
    private static final long GROUP = 42L;

    @Autowired
    private GitLabRouteCredential routes;

    @Autowired
    private GitLabProperties gitLab;

    @Autowired
    private IdentityProviderRepository providers;

    @Autowired
    private RepositoryRepository repositories;

    @Autowired
    private RepositoryToMonitorRepository monitors;

    @Override
    IntegrationKind kind() {
        return IntegrationKind.GITLAB;
    }

    @Override
    Connection connection(Workspace workspace) {
        String origin = gitLab.defaultServerUrl();
        return connection(workspace, origin, new GitLabConfig(origin, GROUP, null));
    }

    @Override
    HookSet hooks() {
        return ConnectionHookFixtures.groupHook(41L, null);
    }

    @Override
    String handledEvent() {
        return "push";
    }

    @Override
    Map<String, String> unhandledEvents() {
        return Map.of("tag_push", "tag_push");
    }

    @Override
    Delivery delivery(Connection connection, String event, String id) {
        return signed(
                connection, "tag_push".equals(event) ? "Tag Push Hook" : "Push Hook", id, """
                {"object_kind":"%s","private":"%s"}
                """.formatted(event, id));
    }

    @Override
    Change change(Connection connection) {
        var workspace = workspace(connection);
        long nativeId = Objects.requireNonNull(workspace.getId());
        String path = workspace.getAccountLogin() + "/app";
        monitors.saveAndFlush(WorkspaceTestFixtures.repositoryMonitor(workspace, path, nativeId));
        var provider =
                providers.saveAndFlush(new IdentityProvider(IdentityProviderType.GITLAB, gitLab.defaultServerUrl()));
        return MilestoneChange.inRepository(
                jdbc,
                repositories,
                provider,
                nativeId,
                path,
                (title, updatedAt, id) -> signed(
                        connection, "Milestone Hook", id, """
                        {"object_kind":"milestone","event_type":"milestone","action":"update",
                         "project":{"id":%d,"name":"app","path_with_namespace":"%s"},
                         "object_attributes":{"id":801,"iid":1,"project_id":%d,"title":"%s","state":"active",
                          "created_at":"2026-01-01T00:00:00Z","updated_at":"%s"}}
                        """.formatted(nativeId, path, nativeId, title, updatedAt)));
    }

    private Delivery signed(Connection connection, String hook, String id, String body) {
        long connectionId = Objects.requireNonNull(connection.getId());
        var workspace = workspace(connection);
        var held = held(connection);
        var issued = routes.issue(new GitLabHookRoute(
                connectionId,
                Objects.requireNonNull(workspace.getId()),
                gitLab.defaultServerUrl(),
                GROUP,
                workspace.getAccountLogin(),
                Objects.requireNonNull(held.registration()),
                held.single().orElseThrow().id(),
                null));
        return new Delivery(
                "/webhooks/gitlab/connections/" + connectionId + "/" + issued.keyId() + "/" + issued.routeId(),
                Map.of(
                        signatureHeader(),
                        issued.token(),
                        "X-Gitlab-Event",
                        hook,
                        "X-Gitlab-Event-UUID",
                        id,
                        "X-Gitlab-Webhook-UUID",
                        id),
                body);
    }

    @Override
    String signatureHeader() {
        return "X-Gitlab-Token";
    }

    @Override
    String bodyNotSignedBecause() {
        return "GitLab sends the secret token of the hook and signs no body";
    }
}

package de.tum.cit.aet.hephaestus.work.conformance;

import de.tum.cit.aet.hephaestus.accounts.identity.spi.IntegrationKind;
import de.tum.cit.aet.hephaestus.connections.connection.Connection;
import de.tum.cit.aet.hephaestus.connections.connection.ConnectionConfig;
import de.tum.cit.aet.hephaestus.connections.scm.gitlab.webhook.GitLabRouteCredential;
import de.tum.cit.aet.hephaestus.workspaces.Workspace;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import org.springframework.beans.factory.annotation.Autowired;

class GitLabInboundDeliveryIntegrationTest extends InboundDeliveryContract {
    private static final String ORIGIN = "https://gitlab.example";
    private static final long GROUP = 42L;

    @Autowired
    private GitLabRouteCredential routes;

    @Override
    IntegrationKind kind() {
        return IntegrationKind.GITLAB;
    }

    @Override
    Connection connection(Workspace workspace) {
        return connection(workspace, ORIGIN, new ConnectionConfig.GitLabConfig(ORIGIN, GROUP, null, Set.of(), null));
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
        long connectionId = Objects.requireNonNull(connection.getId());
        var workspace = connection.getWorkspace();
        var issued = routes.issue(new GitLabRouteCredential.Route(
                connectionId, Objects.requireNonNull(workspace.getId()), ORIGIN, GROUP, workspace.getAccountLogin()));
        return new Delivery(
                "/webhooks/gitlab/connections/" + connectionId + "/" + issued.keyId() + "/" + issued.routeId(),
                Map.of(
                        signatureHeader(),
                        issued.token(),
                        "X-Gitlab-Event",
                        "tag_push".equals(event) ? "Tag Push Hook" : "Push Hook",
                        "X-Gitlab-Event-UUID",
                        id,
                        "X-Gitlab-Webhook-UUID",
                        id),
                """
                {"object_kind":"%s","private":"%s"}
                """.formatted(event, id));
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

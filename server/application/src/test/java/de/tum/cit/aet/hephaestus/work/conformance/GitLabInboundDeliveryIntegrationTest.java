package de.tum.cit.aet.hephaestus.work.conformance;

import com.nimbusds.jose.JOSEException;
import com.nimbusds.jose.JWSHeader;
import com.nimbusds.jose.crypto.MACSigner;
import com.nimbusds.jwt.SignedJWT;
import de.tum.cit.aet.hephaestus.accounts.identity.IdentityProviderRepository;
import de.tum.cit.aet.hephaestus.accounts.identity.spi.IdentityProviderType;
import de.tum.cit.aet.hephaestus.accounts.identity.spi.IntegrationKind;
import de.tum.cit.aet.hephaestus.connections.connection.Connection;
import de.tum.cit.aet.hephaestus.connections.connection.ConnectionFixtures;
import de.tum.cit.aet.hephaestus.connections.connection.ConnectionWebhookFixtures;
import de.tum.cit.aet.hephaestus.connections.integrations.WebhookSet;
import de.tum.cit.aet.hephaestus.connections.integrations.gitlab.GitLabCalls;
import de.tum.cit.aet.hephaestus.connections.integrations.gitlab.connection.GitLabConfig;
import de.tum.cit.aet.hephaestus.connections.integrations.gitlab.webhook.GitLabProofFixture;
import de.tum.cit.aet.hephaestus.connections.integrations.gitlab.webhook.GitLabWebhookSecretToken;
import de.tum.cit.aet.hephaestus.testconfig.WorkspaceTestFixtures;
import de.tum.cit.aet.hephaestus.work.scm.domain.repository.RepositoryRepository;
import de.tum.cit.aet.hephaestus.work.workspace.RepositoryToMonitorRepository;
import de.tum.cit.aet.hephaestus.workspaces.AccountType;
import de.tum.cit.aet.hephaestus.workspaces.Workspace;
import java.text.ParseException;
import java.util.Map;
import java.util.Objects;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;

class GitLabInboundDeliveryIntegrationTest extends InboundDeliveryContract {
    private static final long GROUP = 42L;

    @Autowired
    private GitLabWebhookSecretToken routes;

    @Value("${hephaestus.connections.webhook.signing-key}")
    private String presentKey;

    @Autowired
    private GitLabCalls gitLab;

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
        var connection = connection(workspace, new GitLabConfig(origin, GROUP, null));
        ConnectionFixtures.confirmRoot(
                connection,
                new Connection.Root(GROUP, AccountType.ORG, Objects.requireNonNull(workspace.getAccountLogin()), null));
        return connection;
    }

    @Override
    WebhookSet hooks() {
        return ConnectionWebhookFixtures.groupHook(41L, null);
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
    String presentKey() {
        return presentKey;
    }

    @Override
    String retiredKey() {
        return "test-retired-routing-key-not-real-0123456789";
    }

    @Override
    Delivery delivery(Connection connection, String event, String id, String key) {
        return signed(key, connection, "tag_push".equals(event) ? "Tag Push Hook" : "Push Hook", id, """
                {"object_kind":"%s","private":"%s"}
                """.formatted(
                        event, id));
    }

    @Override
    Change change(Connection connection) {
        var workspace = workspace(connection);
        long nativeId = Objects.requireNonNull(workspace.getId());
        String path = workspace.getAccountLogin() + "/app";
        monitors.saveAndFlush(WorkspaceTestFixtures.repositoryMonitor(
                workspace, Objects.requireNonNull(connection.getId()), path, nativeId));
        var provider = providers
                .findByTypeAndServerUrl(IdentityProviderType.GITLAB, gitLab.defaultServerUrl())
                .orElseThrow();
        return MilestoneChange.inRepository(
                jdbc,
                repositories,
                provider,
                nativeId,
                path,
                (title, updatedAt, id) -> signed(presentKey, connection, "Milestone Hook", id, """
                        {"object_kind":"milestone","event_type":"milestone","action":"update",
                         "project":{"id":%d,"name":"app","path_with_namespace":"%s"},
                         "object_attributes":{"id":801,"iid":1,"project_id":%d,"title":"%s","state":"active",
                          "created_at":"2026-01-01T00:00:00Z","updated_at":"%s"}}
                        """.formatted(
                                nativeId, path, nativeId, title, updatedAt)));
    }

    private Delivery signed(String key, Connection connection, String hook, String id, String body) {
        long connectionId = Objects.requireNonNull(connection.getId());
        var workspace = workspace(connection);
        var held = held(connection);
        var route = GitLabProofFixture.route(
                connectionId,
                Objects.requireNonNull(workspace.getId()),
                gitLab.defaultServerUrl(),
                GROUP,
                Objects.requireNonNull(held.registration()),
                held.single().orElseThrow().id());
        String keyId = routingMac(key, "hephaestus-gitlab-route-key").substring(0, 16);
        String routeId = routingMac(key, "hephaestus-gitlab-route-id\n" + route.canonical())
                .substring(0, 22);
        return new Delivery(
                "/webhooks/gitlab/connections/" + connectionId + "/" + keyId + "/" + routeId,
                Map.of(
                        signatureHeader(),
                        token(routes.issue(route).token(), keyId, key),
                        "X-Gitlab-Event",
                        hook,
                        "X-Gitlab-Event-UUID",
                        id,
                        "X-Gitlab-Webhook-UUID",
                        id),
                body);
    }

    /** The token of the server, signed with the key of the test. */
    private String token(String token, String keyId, String key) {
        try {
            var issued = SignedJWT.parse(token);
            var signed = new SignedJWT(
                    new JWSHeader.Builder(issued.getHeader()).keyID(keyId).build(), issued.getJWTClaimsSet());
            signed.sign(new MACSigner(key));
            return signed.serialize();
        } catch (ParseException | JOSEException e) {
            throw new IllegalStateException(e);
        }
    }

    @Override
    String signatureHeader() {
        return "X-Gitlab-Token";
    }

    @Override
    String bodyNotSignedBecause() {
        return "GitLab sends the secret token of the webhook and signs no body";
    }
}

package de.tum.cit.aet.hephaestus.mentor.conversation;

import static org.assertj.core.api.Assertions.assertThat;

import de.tum.cit.aet.hephaestus.accounts.auth.audit.AuthEventRepository;
import de.tum.cit.aet.hephaestus.accounts.auth.domain.AiChoice;
import de.tum.cit.aet.hephaestus.accounts.auth.spi.AccountDirectory;
import de.tum.cit.aet.hephaestus.mentor.conversation.turn.ConversationRefusal;
import de.tum.cit.aet.hephaestus.platform.web.RequestReference;
import de.tum.cit.aet.hephaestus.testconfig.LlmCatalogTestFixtures;
import de.tum.cit.aet.hephaestus.work.scm.domain.user.User;
import de.tum.cit.aet.hephaestus.workflows.catalog.LlmConnectionRepository;
import de.tum.cit.aet.hephaestus.workflows.catalog.LlmModelRepository;
import de.tum.cit.aet.hephaestus.workflows.config.WorkspaceModelAssignmentRepository;
import de.tum.cit.aet.hephaestus.workspaces.AbstractWorkspaceIntegrationTest;
import de.tum.cit.aet.hephaestus.workspaces.AccountType;
import de.tum.cit.aet.hephaestus.workspaces.Membership.WorkspaceRole;
import de.tum.cit.aet.hephaestus.workspaces.Workspace;
import de.tum.cit.aet.hephaestus.workspaces.WorkspaceRepository;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.TreeMap;
import java.util.UUID;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.core.ParameterizedTypeReference;
import org.springframework.http.HttpMethod;
import org.springframework.http.MediaType;
import org.springframework.test.web.reactive.server.WebTestClient;

/**
 * Who may use Hephaestus in the app: a member of the workspace, decided per request from workspace state. No
 * account-wide grant is involved, so none of these tokens carries an authority beyond the instance administrator's
 * own.
 */
class ConversationAccessIntegrationTest extends AbstractWorkspaceIntegrationTest {

    /** Signs in as the user with login {@code conversation}; carries no authority. */
    private static final String MEMBER = "mock-jwt-token-for-mentor-user";

    @Autowired
    private WebTestClient client;

    @Autowired
    private WorkspaceRepository workspaces;

    @Autowired
    private LlmConnectionRepository connections;

    @Autowired
    private LlmModelRepository models;

    @Autowired
    private WorkspaceModelAssignmentRepository bindings;

    @Autowired
    private ConversationRepository conversationRepository;

    @Autowired
    private AccountDirectory accounts;

    @Autowired
    private AuthEventRepository authEvents;

    private User member;

    @BeforeEach
    void setUp() {
        member = persistUser("mentor");
        // Hephaestus answers nobody who has not chosen an AI.
        accounts.setAiChoice(accountId(member), AiChoice.CLOUD, "2026-12-23");
    }

    private Workspace workspace(String slug) {
        Workspace workspace = createWorkspace(slug, slug, slug, AccountType.ORG, persistUser("owner-" + slug));
        ensureOwnerMembership(workspace);
        workspace = workspaces.save(workspace);
        var connection = connections.save(LlmCatalogTestFixtures.connection(slug));
        var model = models.save(LlmCatalogTestFixtures.cloudModel(connection, slug, "ask-model"));
        bindings.save(LlmCatalogTestFixtures.conversationBinding(workspace, model));
        return workspace;
    }

    private WebTestClient.ResponseSpec ask(String bearer, Workspace workspace) {
        return client.post()
                .uri("/workspaces/{slug}/conversation/turns", workspace.getWorkspaceSlug())
                .headers(headers -> headers.setBearerAuth(bearer))
                .contentType(MediaType.APPLICATION_JSON)
                .bodyValue(Map.of("requestId", UUID.randomUUID(), "text", "hi"))
                .exchange();
    }

    private WebTestClient.ResponseSpec conversation(String bearer, Workspace workspace) {
        return client.get()
                .uri("/workspaces/{slug}/conversation", workspace.getWorkspaceSlug())
                .headers(headers -> headers.setBearerAuth(bearer))
                .exchange();
    }

    @Test
    void shouldStoreAMembersQuestionWhenTheWorkspaceHasHephaestusOn() {
        Workspace workspace = workspace("conversation-access-member");
        ensureMembership(workspace, member, WorkspaceRole.MEMBER);

        ask(MEMBER, workspace).expectStatus().isOk().expectBody(Void.class);

        assertThat(conversationRepository.findMain(workspace.getId(), accountId(member)))
                .isPresent();
        conversation(MEMBER, workspace).expectStatus().isOk().expectBody(Void.class);
    }

    @Test
    void shouldDecideEachWorkspaceOnItsOwnWhenOneSignInSwitchesBetweenWorkspaces() {
        Workspace own = workspace("conversation-access-own");
        Workspace foreign = workspace("conversation-access-foreign");
        ensureMembership(own, member, WorkspaceRole.MEMBER);

        ask(MEMBER, own).expectStatus().isOk().expectBody(Void.class);
        ask(MEMBER, foreign).expectStatus().isNotFound().expectBody(Void.class);
        conversation(MEMBER, foreign).expectStatus().isNotFound().expectBody(Void.class);
        assertThat(conversationRepository.findMain(foreign.getId(), accountId(member)))
                .isEmpty();
    }

    @Test
    void shouldAnswerNotFoundWhenAWorkspacePublicActivityEnabledAndTheReaderIsNoMember() {
        Workspace workspace = workspace("conversation-access-public");
        workspace.setPublicActivityEnabled(true);
        workspaces.save(workspace);

        // A public workspace does not admit a signed-in non-member: the filter answers as for a missing workspace.
        conversation(MEMBER, workspace).expectStatus().isNotFound().expectBody(Void.class);
        ask(MEMBER, workspace).expectStatus().isNotFound().expectBody(Void.class);
        client.get()
                .uri("/workspaces/{slug}/conversation/entries", workspace.getWorkspaceSlug())
                .exchange()
                .expectStatus()
                .isUnauthorized()
                .expectBody(Void.class);
    }

    @Test
    void shouldAnswerAnInstanceAdminWhoIsNoMemberLikeAnyNonMemberAndWriteNothing() {
        Workspace workspace = workspace("conversation-access-elevated");
        long adminId = Objects.requireNonNull(
                persistInstanceAdmin("Elevated administrator").getId());
        String administrator = "mock-jwt-admin-" + adminId;

        // Hephaestus is for the workspace's own members: to an instance admin who is not one, every conversation
        // route answers as for an unknown workspace, before any elevation.
        for (var route : List.of(
                new Probe(HttpMethod.POST, "/conversation/turns", Map.of("requestId", UUID.randomUUID(), "text", "hi")),
                new Probe(HttpMethod.GET, "/conversation", null),
                new Probe(HttpMethod.DELETE, "/conversation/entries/" + UUID.randomUUID(), null),
                new Probe(HttpMethod.GET, "/conversation/events", null))) {
            assertThat(notFound(administrator, workspace, route))
                    .as(route.path())
                    .isEqualTo(notFound(MEMBER, workspace, route));
        }
        assertThat(conversationRepository.findMain(workspace.getId(), adminId)).isEmpty();
        assertThat(authEvents.findByAccountSince(adminId, Instant.EPOCH)).isEmpty();

        // Elevation still administers the workspace, its model assignments included.
        client.get()
                .uri("/workspaces/{slug}/model-assignments", workspace.getWorkspaceSlug())
                .headers(headers -> headers.setBearerAuth(administrator))
                .exchange()
                .expectStatus()
                .isOk()
                .expectBody(Void.class);
    }

    private record Probe(
            HttpMethod method, String path, @Nullable Object body) {}

    /** The 404 problem the route answers, without the request reference that differs per request. */
    private Map<String, Object> notFound(String bearer, Workspace workspace, Probe probe) {
        var request = client.method(probe.method())
                .uri("/workspaces/{slug}" + probe.path(), workspace.getWorkspaceSlug())
                .headers(headers -> headers.setBearerAuth(bearer));
        if (probe.path().endsWith("/events")) {
            request = request.accept(MediaType.TEXT_EVENT_STREAM);
        }
        Object body = probe.body();
        var answer = new TreeMap<>(Objects.requireNonNull((body == null
                        ? request.exchange()
                        : request.contentType(MediaType.APPLICATION_JSON)
                                .bodyValue(body)
                                .exchange())
                .expectStatus()
                .isNotFound()
                .expectBody(new ParameterizedTypeReference<Map<String, Object>>() {})
                .returnResult()
                .getResponseBody()));
        answer.remove(RequestReference.PROPERTY);
        return answer;
    }

    @Test
    void shouldKeepTheConversationReadableAndRefuseNewQuestionsWhenTheMemberChoseNoAi() {
        Workspace workspace = workspace("conversation-access-no-ai");
        ensureMembership(workspace, member, WorkspaceRole.MEMBER);
        client.put()
                .uri("/workspaces/{slug}/onboarding/me/ai-choice", workspace.getWorkspaceSlug())
                .headers(headers -> headers.setBearerAuth(MEMBER))
                .contentType(MediaType.APPLICATION_JSON)
                .bodyValue(Map.of("choice", "NO_AI", "wordingVersion", "2026-12-23"))
                .exchange()
                .expectStatus()
                .isOk()
                .expectBody()
                .jsonPath("$.aiChoice")
                .isEqualTo("NO_AI");

        conversation(MEMBER, workspace).expectStatus().isOk().expectBody(Void.class);
        ask(MEMBER, workspace)
                .expectStatus()
                .isEqualTo(409)
                .expectBody()
                .jsonPath("$.detail")
                .isEqualTo(ConversationRefusal.NO_AI.userMessage());
        assertThat(conversationRepository.findMain(workspace.getId(), accountId(member)))
                .isEmpty();
    }
}

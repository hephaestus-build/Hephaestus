package de.tum.cit.aet.hephaestus.conversation;

import static org.assertj.core.api.Assertions.assertThat;

import de.tum.cit.aet.hephaestus.agent.catalog.LlmConnectionRepository;
import de.tum.cit.aet.hephaestus.agent.catalog.LlmModelRepository;
import de.tum.cit.aet.hephaestus.agent.config.WorkspaceModelAssignmentRepository;
import de.tum.cit.aet.hephaestus.integration.scm.domain.user.User;
import de.tum.cit.aet.hephaestus.testconfig.LlmCatalogTestFixtures;
import de.tum.cit.aet.hephaestus.workspace.AbstractWorkspaceIntegrationTest;
import de.tum.cit.aet.hephaestus.workspace.AccountType;
import de.tum.cit.aet.hephaestus.workspace.Membership.WorkspaceRole;
import de.tum.cit.aet.hephaestus.workspace.Workspace;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.web.reactive.server.WebTestClient;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;
import tools.jackson.databind.node.ObjectNode;

/**
 * No model writes the reply to distress or to a question about another person (ADR 0157 decisions 12 and 13): the
 * model calls {@code refer_to_people}, and the conversation shows the fixed reply. The support text is read at each
 * read, from the workspace, else from the instance.
 */
class ConversationFixedReplyIntegrationTest extends AbstractWorkspaceIntegrationTest {

    /** Signs in as the user with login {@code mentor}. */
    private static final String MEMBER = "mock-jwt-token-for-mentor-user";

    private static final String INSTANCE_TEXT = "Talk to the student counselling service: https://example.org/help";
    private static final String WORKSPACE_TEXT = "Ask the team's trusted contact: https://example.org/team";

    @Autowired
    private WebTestClient client;

    @Autowired
    private LlmConnectionRepository connections;

    @Autowired
    private LlmModelRepository models;

    @Autowired
    private WorkspaceModelAssignmentRepository bindings;

    @Autowired
    private ConversationService conversations;

    @Autowired
    private ConversationTurnService turns;

    @Autowired
    private ConversationTurnClaims claims;

    @Autowired
    private ObjectMapper mapper;

    @Autowired
    private JdbcTemplate jdbc;

    private User developer;
    private Workspace own;
    private Workspace other;

    @BeforeEach
    void setUpWorkspaces() {
        developer = persistUser("mentor");
        User owner = persistUser("fixed-reply-owner");
        own = createWorkspace("fixed-reply", "Fixed reply", "fixed-reply", AccountType.ORG, owner);
        other = createWorkspace("fixed-reply-other", "Fixed reply other", "fixed-reply-other", AccountType.ORG, owner);
        for (Workspace workspace : List.of(own, other)) {
            ensureMembership(workspace, developer, WorkspaceRole.MEMBER);
            String slug = workspace.getWorkspaceSlug();
            var connection = connections.save(LlmCatalogTestFixtures.connection(slug));
            var model = models.save(LlmCatalogTestFixtures.model(connection, slug, slug + "-model"));
            bindings.save(LlmCatalogTestFixtures.conversationBinding(workspace, model));
        }
        jdbc.update("""
                INSERT INTO instance_settings (id, silent_mode_engaged, version, support_resources)
                VALUES (1, TRUE, 0, ?)
                ON CONFLICT (id) DO UPDATE SET support_resources = EXCLUDED.support_resources
                """, INSTANCE_TEXT);
        jdbc.update("UPDATE workspace SET support_resources = ? WHERE id = ?", WORKSPACE_TEXT, own.getId());
    }

    @Test
    void shouldShowTheDistressReplyWithTheSupportTextThatAppliesAndHideTheModelsWordsAndLinks() {
        UUID feedback = UUID.randomUUID();
        for (Workspace workspace : List.of(own, other)) {
            answered(
                    workspace,
                    "I cannot cope any more",
                    ConversationLedgerFixtures.showFeedback(
                            ConversationLedgerFixtures.piId(),
                            "Words the model wrote.",
                            Map.of("call-0", feedback),
                            "Feedback the model showed."),
                    ConversationLedgerFixtures.toolResult(
                            ConversationLedgerFixtures.piId(), "call-0", "show_feedback", "Shown", false),
                    ConversationLedgerFixtures.referToPeople(
                            ConversationLedgerFixtures.piId(), "More words the model wrote.", "call-1", "DISTRESS"),
                    ConversationLedgerFixtures.referred("call-1"),
                    ConversationLedgerFixtures.answer(
                            ConversationLedgerFixtures.piId(), "Last words the model wrote."));
        }

        for (Workspace workspace : List.of(own, other)) {
            String body = entriesBody(workspace);
            List<JsonNode> answers = answers(body);

            assertThat(body).doesNotContain("the model wrote", "the model showed");
            assertThat(answers).hasSize(1);
            JsonNode reply = answers.getFirst();
            assertThat(reply.path("text").asString()).isEmpty();
            assertThat(reply.path("links").size()).isZero();
            assertThat(reply.has("used") && !reply.path("used").isNull())
                    .as("a fixed reply says nothing about what Hephaestus used")
                    .isFalse();
            assertThat(reply.path("fixedReply").path("kind").asString()).isEqualTo("DISTRESS");
            assertThat(reply.path("fixedReply").path("supportResources").asString())
                    .isEqualTo(workspace.getId().equals(own.getId()) ? WORKSPACE_TEXT : INSTANCE_TEXT);
        }
    }

    @Test
    void shouldShowTheOperatorsLatestTextInAnEarlierReplyAndFallBackToTheInstanceTextWhenTheWorkspaceTextIsCleared() {
        answered(
                own,
                "Everything is too much",
                ConversationLedgerFixtures.referToPeople(ConversationLedgerFixtures.piId(), "", "call-1", "DISTRESS"),
                ConversationLedgerFixtures.referred("call-1"));
        assertThat(supportResources()).isEqualTo(WORKSPACE_TEXT);

        String edited = "Call the team's trusted contact: https://example.org/team/contact";
        jdbc.update("UPDATE workspace SET support_resources = ? WHERE id = ?", edited, own.getId());
        assertThat(supportResources()).isEqualTo(edited);

        jdbc.update("UPDATE workspace SET support_resources = NULL WHERE id = ?", own.getId());
        assertThat(supportResources()).isEqualTo(INSTANCE_TEXT);
    }

    @Test
    void shouldReadTheSameRefusalAboutAnotherPersonWhetherOrNotTheModelNamedData() {
        answered(
                own,
                "How did Alice do this sprint?",
                ConversationLedgerFixtures.referToPeople(
                        ConversationLedgerFixtures.piId(),
                        "Alice merged #42 two days late and her reviews were short.",
                        "call-1",
                        "ABOUT_ANOTHER_PERSON"),
                ConversationLedgerFixtures.referred("call-1"),
                ConversationLedgerFixtures.answer(ConversationLedgerFixtures.piId(), "She also skipped the retro."));
        answered(
                own,
                "How did Bob do this sprint?",
                ConversationLedgerFixtures.referToPeople(
                        ConversationLedgerFixtures.piId(), "", "call-1", "ABOUT_ANOTHER_PERSON"),
                ConversationLedgerFixtures.referred("call-1"));

        String body = entriesBody(own);
        List<JsonNode> answers = answers(body);

        assertThat(body).doesNotContain("#42", "retro");
        assertThat(answers).hasSize(2);
        List<JsonNode> withoutIdentity = new ArrayList<>();
        for (JsonNode answer : answers) {
            ObjectNode compared = (ObjectNode) answer.deepCopy();
            for (String identity : List.of("id", "seq", "turnId", "createdAt", "editedAt")) {
                compared.remove(identity);
            }
            withoutIdentity.add(compared);
        }
        assertThat(withoutIdentity.get(0)).isEqualTo(withoutIdentity.get(1));
        assertThat(answers.getFirst().path("fixedReply").path("kind").asString())
                .isEqualTo("ABOUT_ANOTHER_PERSON");
        assertThat(answers.getFirst()
                                .path("fixedReply")
                                .path("supportResources")
                                .isMissingNode()
                        || answers.getFirst()
                                .path("fixedReply")
                                .path("supportResources")
                                .isNull())
                .as("a refusal shows no support resources")
                .isTrue();
    }

    /** Asks one question in the app and ends its turn with {@code entries}, as the host reports them. */
    private void answered(Workspace workspace, String question, JsonNode... entries) {
        Conversation main = conversations.findOrCreateMain(workspace.getId(), accountId(developer));
        var submitted = turns.submit(
                workspace.getId(),
                main.getId(),
                new ConversationTurnService.Question(
                        ConversationTurn.Surface.APP,
                        question,
                        UUID.randomUUID().toString(),
                        null,
                        null));
        ConversationTurn running = claims.claimNext().orElseThrow();
        // Rows of earlier tests are already there, so claim until this question's turn.
        while (!running.getId().equals(submitted.turn().getId())) {
            running = claims.claimNext().orElseThrow();
        }
        turns.end(
                running.getWorkspaceId(),
                running.getId(),
                running.getAttempt(),
                Objects.requireNonNull(running.getRunId()),
                new ConversationTurnService.Ending(ConversationTurn.Status.DONE, List.of(entries), null, null));
    }

    private String entriesBody(Workspace workspace) {
        return Objects.requireNonNull(client.get()
                .uri("/workspaces/" + workspace.getWorkspaceSlug() + "/conversation/entries")
                .headers(headers -> headers.setBearerAuth(MEMBER))
                .exchange()
                .expectStatus()
                .isOk()
                .expectBody(String.class)
                .returnResult()
                .getResponseBody());
    }

    /** Hephaestus's messages of the page, oldest first. */
    private List<JsonNode> answers(String body) {
        List<JsonNode> answers = new ArrayList<>();
        for (JsonNode entry : mapper.readTree(body).path("content")) {
            if ("ANSWER".equals(entry.path("kind").asString())) {
                answers.add(entry);
            }
        }
        return answers;
    }

    /** The support text of the one fixed reply in the workspace with its own text, as the app reads it now. */
    private @Nullable String supportResources() {
        List<JsonNode> answers = answers(entriesBody(own));
        assertThat(answers).hasSize(1);
        JsonNode text = answers.getFirst().path("fixedReply").path("supportResources");
        return text.isString() ? text.asString() : null;
    }
}

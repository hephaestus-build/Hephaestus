package de.tum.cit.aet.hephaestus.mentor.conversation;

import static org.assertj.core.api.Assertions.assertThat;

import de.tum.cit.aet.hephaestus.aimodels.catalog.LlmConnectionRepository;
import de.tum.cit.aet.hephaestus.aimodels.catalog.LlmModelRepository;
import de.tum.cit.aet.hephaestus.aimodels.config.WorkspaceModelAssignmentRepository;
import de.tum.cit.aet.hephaestus.testconfig.LlmCatalogTestFixtures;
import de.tum.cit.aet.hephaestus.testconfig.PostgreSQLTestContainer;
import de.tum.cit.aet.hephaestus.work.scm.domain.user.User;
import de.tum.cit.aet.hephaestus.workspaces.AbstractWorkspaceIntegrationTest;
import de.tum.cit.aet.hephaestus.workspaces.AccountType;
import de.tum.cit.aet.hephaestus.workspaces.Membership.WorkspaceRole;
import de.tum.cit.aet.hephaestus.workspaces.Workspace;
import java.util.List;
import java.util.Objects;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.web.reactive.server.WebTestClient;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * What Hephaestus used lists the sources that the answer's attempt recorded, in the order of their first use, and
 * checks each one again at every read (ADR 0157 decision 8). An answer's basis id is the id of the attempt that wrote
 * it. A goal stays available through an edit, and only Forget makes it unavailable.
 */
class ConversationAnswerRefsIntegrationTest extends AbstractWorkspaceIntegrationTest {

    /** Signs in as the user with login {@code conversation}. */
    private static final String MEMBER = "mock-jwt-token-for-mentor-user";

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
    private ConversationEntryRepository entries;

    @Autowired
    private ConversationTurnContextStore contexts;

    @Autowired
    private TransactionTemplate transactions;

    /** The table owner, which row-level security does not limit. */
    private final JdbcTemplate owner = PostgreSQLTestContainer.ownerJdbc();

    private User developer;
    private Workspace workspace;

    @BeforeEach
    void setUpWorkspace() {
        developer = persistUser("mentor");
        workspace =
                createWorkspace("refs-api", "Hephaestus refs", "refs-api", AccountType.ORG, persistUser("refs-owner"));
        ensureMembership(workspace, developer, WorkspaceRole.MEMBER);
        var connection = connections.save(LlmCatalogTestFixtures.connection("refs-api"));
        var model = models.save(LlmCatalogTestFixtures.model(connection, "refs-api", "refs-model"));
        bindings.save(LlmCatalogTestFixtures.conversationBinding(workspace, model));
    }

    @Test
    void shouldKeepAGoalAvailableThroughAnEditAndMarkItUnavailableAfterForgetEvenWhenANewGoalFollows() {
        long account = accountId(developer);
        UUID goal = UUID.randomUUID();
        owner.update(
                "INSERT INTO personal_goal(account_id, goal_id, words, revision) VALUES (?, ?, 'Write tests first', 1)",
                account,
                goal);
        answered("What should I work on?", List.of(ConversationBasis.Source.goal(goal)));

        refs().jsonPath("$.content[-1:].used.refs[*].kind")
                .isEqualTo(List.of("GOAL"))
                .jsonPath("$.content[-1:].used.refs[*].available")
                .isEqualTo(List.of(true));

        owner.update(
                "UPDATE personal_goal SET words = 'Write smaller tests', revision = 2 WHERE account_id = ?", account);
        refs().jsonPath("$.content[-1:].used.refs[0].available").isEqualTo(List.of(true));

        owner.update("UPDATE personal_goal SET words = NULL, revision = 3 WHERE account_id = ?", account);
        refs().jsonPath("$.content[-1:].used.refs[0].available").isEqualTo(List.of(false));

        owner.update(
                "UPDATE personal_goal SET goal_id = ?, words = 'Review faster', revision = 4 WHERE account_id = ?",
                UUID.randomUUID(),
                account);
        refs().jsonPath("$.content[-1:].used.refs[0].kind")
                .isEqualTo(List.of("GOAL"))
                .jsonPath("$.content[-1:].used.refs[0].available")
                .isEqualTo(List.of(false));
    }

    /** A question in the app records the goal that its situation gave. After a Forget, the answer names no kept goal. */
    @Test
    void shouldNameTheGoalThatAnAnswerInTheAppUsedUntilThePersonForgetsIt() {
        long account = accountId(developer);
        UUID goal = UUID.randomUUID();
        owner.update(
                "INSERT INTO personal_goal(account_id, goal_id, words, revision, workspace_id, workspace_revision)"
                        + " VALUES (?, ?, 'Write tests first', 1, ?, 1)",
                account,
                goal,
                workspace.getId());
        answered("What should I work on?", List.of(ConversationBasis.Source.goal(goal)));

        refs().jsonPath("$.content[-1:].used.refs[*].kind")
                .isEqualTo(List.of("GOAL"))
                .jsonPath("$.content[-1:].used.refs[*].available")
                .isEqualTo(List.of(true));

        owner.update("UPDATE personal_goal SET words = NULL, workspace_id = NULL WHERE account_id = ?", account);
        refs().jsonPath("$.content[-1:].used.refs[*].available").isEqualTo(List.of(false));
    }

    @Test
    void shouldListNoSourceWhenNoAttemptOfThePersonRecordedTheAnswersBasis() {
        answered("What did you read?", List.of());
        refs().jsonPath("$.content[-1:].used.refs").isEqualTo(List.of(List.of()));
    }

    /** Asks and answers a question with the given conversation sources. */
    private UUID answered(String question, List<ConversationBasis.Source> sources) {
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
        UUID asked = running.getId();
        transactions.executeWithoutResult(status -> assertThat(contexts.bindSources(workspace.getId(), asked, sources))
                .isTrue());
        turns.end(
                running.getWorkspaceId(),
                running.getId(),
                running.getAttempt(),
                Objects.requireNonNull(running.getRunId()),
                new ConversationTurnService.Ending(
                        ConversationTurn.Status.DONE,
                        List.of(ConversationLedgerFixtures.answer(ConversationLedgerFixtures.piId(), "Here it is.")),
                        null,
                        null));
        return Objects.requireNonNull(entries.findByWorkspaceIdAndTurnIdAndKindOrderBySeqAsc(
                        workspace.getId(), submitted.turn().getId(), ConversationEntry.Kind.ANSWER)
                .getLast()
                .getBasisId());
    }

    private WebTestClient.BodyContentSpec refs() {
        return client.get()
                .uri("/workspaces/refs-api/conversation/entries")
                .headers(headers -> headers.setBearerAuth(MEMBER))
                .exchange()
                .expectStatus()
                .isOk()
                .expectBody();
    }
}

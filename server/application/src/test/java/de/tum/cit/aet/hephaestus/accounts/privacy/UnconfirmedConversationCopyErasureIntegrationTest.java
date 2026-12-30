package de.tum.cit.aet.hephaestus.accounts.privacy;

import static org.assertj.core.api.Assertions.assertThat;

import de.tum.cit.aet.hephaestus.accounts.auth.domain.Account;
import de.tum.cit.aet.hephaestus.accounts.privacy.PersonDataService.CopyHandler;
import de.tum.cit.aet.hephaestus.mentor.conversation.Conversation;
import de.tum.cit.aet.hephaestus.mentor.conversation.ConversationLedgerFixtures;
import de.tum.cit.aet.hephaestus.mentor.conversation.ConversationLlmConfig;
import de.tum.cit.aet.hephaestus.mentor.conversation.ConversationService;
import de.tum.cit.aet.hephaestus.mentor.conversation.ConversationTurn;
import de.tum.cit.aet.hephaestus.mentor.conversation.ConversationTurnClaims;
import de.tum.cit.aet.hephaestus.mentor.conversation.ConversationTurnService;
import de.tum.cit.aet.hephaestus.mentor.conversation.turn.ConversationTurnCompletion;
import de.tum.cit.aet.hephaestus.mentor.conversation.turn.ConversationTurnStarter;
import de.tum.cit.aet.hephaestus.mentor.feedback.ConversationFeedbackRows;
import de.tum.cit.aet.hephaestus.testconfig.LlmCatalogTestFixtures;
import de.tum.cit.aet.hephaestus.work.scm.domain.user.User;
import de.tum.cit.aet.hephaestus.workspaces.AbstractWorkspaceIntegrationTest;
import de.tum.cit.aet.hephaestus.workspaces.AccountType;
import de.tum.cit.aet.hephaestus.workspaces.Membership;
import de.tum.cit.aet.hephaestus.workspaces.Workspace;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicLong;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.support.TransactionTemplate;
import tools.jackson.databind.JsonNode;

/**
 * A person's erasure and the copy that an answer of an earlier release made in Hephaestus. A receipt or the upgrade
 * settled it, and no Slack reply can hold its words: the answer went to the app, or its turn failed. The erasure then
 * needs no administrator. A claim that nothing settled waits. {@code SlackAnswerErasureIntegrationTest} has the answers
 * in Slack.
 */
class UnconfirmedConversationCopyErasureIntegrationTest extends AbstractWorkspaceIntegrationTest {
    private static final ConversationLlmConfig ADMITTED = LlmCatalogTestFixtures.admittedConversationConfig();
    private static final String WORDS = "Pin the base image by digest in the release workflow.";
    private static final String TEAM = "T0CLAIMED";
    private static final String CHANNEL = "D0CLAIMED";
    private static final AtomicLong SLACK_TS = new AtomicLong();

    @Autowired
    private ConversationService conversations;

    @Autowired
    private ConversationTurnService turns;

    @Autowired
    private ConversationTurnClaims claims;

    @Autowired
    private ConversationTurnCompletion completion;

    @Autowired
    private PersonDataService personData;

    @Autowired
    private AccountDeletionAdmission deletions;

    @Autowired
    private TransactionTemplate transactions;

    @Autowired
    private JdbcTemplate jdbc;

    private Workspace workspace;
    private long developer;
    private long administrator;
    private Conversation main;

    @BeforeEach
    void setUpDeveloperConversation() {
        User owner = persistUser("unconfirmed-copy-owner");
        workspace = createWorkspace("unconfirmed-copy", "Hephaestus", "unconfirmed-copy-org", AccountType.ORG, owner);
        User user = persistUser("unconfirmed-copy-developer");
        ensureMembership(workspace, user, Membership.WorkspaceRole.MEMBER);
        developer = accountId(user);
        administrator =
                Objects.requireNonNull(persistInstanceAdmin("Administrator").getId());
        main = conversations.findOrCreateMain(workspace.getId(), developer);
        conversations.bindSlackIdentity(workspace.getId(), main.getId(), TEAM, "U0CLAIMED", CHANNEL);
    }

    /** The answer stopped after it showed the feedback; nothing left Hephaestus. */
    @Test
    void shouldEraseAPersonWhoseAppAnswerStoppedAfterItShowedTheirFeedback() {
        Asked asked = ask(main, ConversationTurn.Surface.APP);
        UUID feedback = claimed(asked.turn());
        turns.stop(workspace.getId(), asked.turn().getId());
        end(asked.turn(), ConversationTurn.Status.STOPPED, showing(feedback));
        ConversationFeedbackRows.unconfirmedAtUpgrade(jdbc, workspace.getId(), feedback);
        assertThat(settled(feedback)).isEqualTo("UNCONFIRMED/WRITE_STARTED/-");

        var preview = personData.preview(administrator, developer, List.of());
        assertThat(preview.externalDeliveries()).isEmpty();
        personData.requestErasure(preview.request().getId(), administrator, false, false);
        personData.run(preview.request().getId());

        assertComplete(preview.request().getId());
        assertThat(copies(feedback)).isZero();
        assertThat(unredactedAnswers(asked.turn()))
                .as("the step redacts the claimed turn (#5446)")
                .isZero();
    }

    /** The developer's own account deletion finishes, and waits for no instance admin. */
    @Test
    void shouldFinishTheDevelopersAccountDeletionWhenTheirAppAnswerStopped() {
        Asked asked = ask(main, ConversationTurn.Surface.APP);
        UUID feedback = claimed(asked.turn());
        turns.stop(workspace.getId(), asked.turn().getId());
        end(asked.turn(), ConversationTurn.Status.STOPPED, showing(feedback));
        ConversationFeedbackRows.unconfirmedAtUpgrade(jdbc, workspace.getId(), feedback);
        assertThat(settled(feedback)).isEqualTo("UNCONFIRMED/WRITE_STARTED/-");

        assertThat(deletions.requestDeletion(developer)).isEqualTo(AccountDeletionAdmission.Finish.HEPHAESTUS);
        personData.eraseForAccount(developer);

        assertThat(accountRepository.findById(developer).orElseThrow().getStatus())
                .isEqualTo(Account.Status.DELETED);
        assertThat(copies(feedback)).isZero();
    }

    /** A failed Slack turn posts a failure notice without the feedback's words. */
    @Test
    void shouldKeepTheCopyOfAFailedSlackTurnInsideHephaestus() {
        Asked asked = ask(main, ConversationTurn.Surface.SLACK);
        UUID feedback = claimed(asked.turn());
        end(asked.turn(), ConversationTurn.Status.FAILED, showing(feedback));
        ConversationFeedbackRows.unconfirmedAtUpgrade(jdbc, workspace.getId(), feedback);
        assertThat(settled(feedback)).isEqualTo("UNCONFIRMED/WRITE_STARTED/-");

        assertThat(personData.preview(administrator, developer, List.of()).externalDeliveries())
                .isEmpty();
    }

    /** #5447 A7: an answer delivered in the app showed the feedback inside Hephaestus only, which the erasure redacts. */
    @Test
    void shouldKeepADeliveredAppAnswerInsideHephaestus() {
        Asked asked = ask(main, ConversationTurn.Surface.APP);
        UUID feedback = claimed(asked.turn());
        end(asked.turn(), ConversationTurn.Status.DONE, showing(feedback));
        ConversationFeedbackRows.delivered(
                jdbc,
                workspace.getId(),
                asked.turn().getId(),
                answers(asked.turn()).getFirst(),
                feedback);

        var preview = personData.preview(administrator, developer, List.of());
        assertThat(preview.externalDeliveries()).isEmpty();
        personData.requestErasure(preview.request().getId(), administrator, false, false);
        personData.run(preview.request().getId());

        assertComplete(preview.request().getId());
    }

    /**
     * A claim without a receipt may still be on its way to Slack. The preview lists it for the administrator, and the
     * erasure is admitted and waits for it with its hold.
     */
    @Test
    void shouldWaitForAClaimThatNoReceiptSettled() {
        Asked asked = ask(main, ConversationTurn.Surface.SLACK);
        UUID feedback = claimed(asked.turn());

        var preview = personData.preview(administrator, developer, List.of());
        assertThat(preview.copies()).anySatisfy(copy -> {
            assertThat(copy.handler()).isEqualTo(CopyHandler.ADMINISTRATOR);
            assertThat(copy.locator()).contains("of feedback " + feedback).contains("an answer without a receipt");
        });
        UUID request = preview.request().getId();
        personData.requestErasure(request, administrator, false, false);

        var stopped = personData.get(request).request();
        assertThat(stopped.getState()).isEqualTo(PersonDataRequest.State.FAILED);
        assertThat(stopped.getFailureCode()).isEqualTo("EXTERNAL_COPIES_REQUIRE_REMOVAL");
        assertThat(jdbc.queryForObject("SELECT status FROM account WHERE id=?", String.class, developer))
                .as("the erasure is admitted")
                .isEqualTo("DELETING");
    }

    private record Asked(
            ConversationTurn turn, UUID question, @Nullable String slackTs) {}

    /** A claimed and admitted attempt of a new question in the conversation. */
    private Asked ask(Conversation conversation, ConversationTurn.Surface surface) {
        String ts = surface == ConversationTurn.Surface.SLACK ? nextSlackTs() : null;
        var submitted = turns.submit(
                workspace.getId(),
                conversation.getId(),
                new ConversationTurnService.Question(
                        surface, "What did the review say?", UUID.randomUUID().toString(), ts, null));
        ConversationTurn turn = claims.claim(submitted.turn());
        admit(turn);
        return new Asked(turn, submitted.question().getId(), ts);
    }

    private void admit(ConversationTurn turn) {
        transactions.executeWithoutResult(tx -> turns.admit(
                turn.getWorkspaceId(),
                turn.getId(),
                turn.getAttempt(),
                Objects.requireNonNull(turn.getRunId()),
                ConversationTurnStarter.admission(ADMITTED).toJson()));
    }

    /** The developer's feedback that the attempt claimed through {@code show_feedback}. */
    private UUID claimed(ConversationTurn turn) {
        return ConversationFeedbackRows.claimedBy(jdbc, workspace.getId(), developer, turn.getId(), WORDS);
    }

    private static List<JsonNode> showing(UUID feedback) {
        return List.of(
                ConversationLedgerFixtures.showFeedback(
                        ConversationLedgerFixtures.piId(), "Here is what I saw.", Map.of("call-1", feedback), WORDS),
                ConversationLedgerFixtures.toolResult(
                        ConversationLedgerFixtures.piId(), "call-1", "show_feedback", "Shown", false));
    }

    private void end(ConversationTurn turn, ConversationTurn.Status outcome, List<JsonNode> entries) {
        completion.end(
                turn.getWorkspaceId(),
                turn.getId(),
                turn.getAttempt(),
                Objects.requireNonNull(turn.getRunId()),
                new ConversationTurnCompletion.Ending(
                        outcome, entries, outcome == ConversationTurn.Status.FAILED ? "x" : null, null, null));
    }

    private String settled(UUID feedback) {
        return ConversationFeedbackRows.settled(jdbc, feedback);
    }

    private void assertComplete(UUID request) {
        var receipt = personData.get(request).request();
        assertThat(receipt.getState())
                .as("erasure failure: %s", receipt.getFailureCode())
                .isEqualTo(PersonDataRequest.State.COMPLETE);
    }

    private long copies(UUID feedback) {
        return Objects.requireNonNull(
                jdbc.queryForObject("SELECT count(*) FROM feedback_copy WHERE feedback_id=?", Long.class, feedback));
    }

    private long unredactedAnswers(ConversationTurn turn) {
        return Objects.requireNonNull(jdbc.queryForObject(
                "SELECT count(*) FROM conversation_entry WHERE turn_id=? AND kind='ANSWER' AND redacted_at IS NULL",
                Long.class,
                turn.getId()));
    }

    private List<UUID> answers(ConversationTurn turn) {
        return jdbc
                .queryForList(
                        "SELECT id FROM conversation_entry WHERE turn_id=? AND kind='ANSWER' ORDER BY seq",
                        UUID.class,
                        turn.getId())
                .stream()
                .map(Objects::requireNonNull)
                .toList();
    }

    private static String nextSlackTs() {
        return "1700000000." + String.format("%06d", SLACK_TS.incrementAndGet());
    }
}

package de.tum.cit.aet.hephaestus.agentruns.run;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.assertj.core.api.Assertions.catchThrowableOfType;
import static org.awaitility.Awaitility.await;

import de.tum.cit.aet.hephaestus.mentor.conversation.Conversation;
import de.tum.cit.aet.hephaestus.mentor.conversation.ConversationService;
import de.tum.cit.aet.hephaestus.mentor.conversation.ConversationTurn;
import de.tum.cit.aet.hephaestus.mentor.conversation.ConversationTurnClaims;
import de.tum.cit.aet.hephaestus.mentor.conversation.ConversationTurnRepository;
import de.tum.cit.aet.hephaestus.mentor.conversation.ConversationTurnService;
import de.tum.cit.aet.hephaestus.mentor.conversation.turn.ConversationTurnCompletion;
import de.tum.cit.aet.hephaestus.platform.errors.EntityNotFoundException;
import de.tum.cit.aet.hephaestus.testconfig.HeldTransaction;
import de.tum.cit.aet.hephaestus.work.scm.domain.user.User;
import de.tum.cit.aet.hephaestus.workspaces.AbstractWorkspaceIntegrationTest;
import de.tum.cit.aet.hephaestus.workspaces.AccountType;
import de.tum.cit.aet.hephaestus.workspaces.Membership;
import de.tum.cit.aet.hephaestus.workspaces.Workspace;
import de.tum.cit.aet.hephaestus.workspaces.authority.AuthorityBoundary;
import de.tum.cit.aet.hephaestus.workspaces.authority.AuthorityRefusal;
import de.tum.cit.aet.hephaestus.workspaces.authority.AuthorityRefusedException;
import java.time.Duration;
import java.util.Objects;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.dao.CannotAcquireLockException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.web.reactive.server.WebTestClient;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * The authorization recheck (ADR 0134): when the work of a run may not go on for its person, the run's next boundary
 * refuses with its reason and ends the run with its domain row. The runs of others go on.
 */
class AuthorityFenceTest extends AbstractWorkspaceIntegrationTest {

    @Autowired
    private AgentRunAuthority authority;

    @Autowired
    private ConversationService conversations;

    @Autowired
    private ConversationTurnService turns;

    @Autowired
    private ConversationTurnRepository turnRepository;

    @Autowired
    private ConversationTurnClaims claims;

    @Autowired
    private JdbcTemplate jdbc;

    @Autowired
    private WebTestClient client;

    @Autowired
    private TransactionTemplate transactions;

    private Workspace workspace;
    private long asker;
    private Conversation conversation;

    @BeforeEach
    void setUpMember() {
        String suffix = UUID.randomUUID().toString().substring(0, 8);
        User owner = persistUser("fence-owner-" + suffix);
        workspace = createWorkspace("fence-" + suffix, "Fence", "fence-org-" + suffix, AccountType.ORG, owner);
        User member = persistUser("fence-member-" + suffix);
        ensureMembership(workspace, member, Membership.WorkspaceRole.MEMBER);
        asker = accountId(member);
        signInAndChooseCloud(asker);
        conversation = conversations.findOrCreateMain(workspace.getId(), asker);
    }

    @Test
    void shouldRefuseTheNextContextReadWhenTheAskerLostTheirMembership() {
        ConversationTurn turn = runningTurn();
        AgentRunFence fence = fence(turn);

        jdbc.update("DELETE FROM membership WHERE workspace_id = ? AND account_id = ?", workspace.getId(), asker);

        var refused = catchThrowableOfType(
                AuthorityRefusedException.class, () -> authority.require(fence, AuthorityBoundary.CONTEXT_READ));
        assertThat(refused.refusal())
                .isEqualTo(new AuthorityRefusal(
                        AuthorityBoundary.CONTEXT_READ, AuthorityRefusal.Reason.WORKSPACE_AUTHORITY_NARROWED));
        assertThat(jdbc.queryForObject(
                        "SELECT state || '/' || stop_reason FROM agent_run WHERE id = ? AND workspace_id = ?",
                        String.class,
                        fence.runId(),
                        workspace.getId()))
                .isEqualTo("ENDED/AUTHORITY_CHANGED");
        ConversationTurn ended = turnRepository.findById(turn.getId()).orElseThrow();
        assertThat(ended.getStatus()).isEqualTo(ConversationTurn.Status.FAILED);
        assertThat(ended.getError()).isEqualTo(ConversationTurnCompletion.ACCESS_CHANGED);
    }

    @Test
    void shouldEndAQuestionWhenItsAskerIsBlockedButNotWhenAColleagueIs() {
        long colleague = colleague();
        ConversationTurn turn = runningTurn();

        jdbc.update("UPDATE account SET status = 'BLOCKED' WHERE id = ?", colleague);
        assertThatCode(() -> authority.require(fence(turn), AuthorityBoundary.MODEL_DISPATCH))
                .doesNotThrowAnyException();
        assertThat(statusOf(turn)).isEqualTo(ConversationTurn.Status.RUNNING);

        jdbc.update("UPDATE account SET status = 'BLOCKED' WHERE id = ?", asker);
        var refused = catchThrowableOfType(
                AuthorityRefusedException.class,
                () -> authority.require(fence(turn), AuthorityBoundary.MODEL_DISPATCH));
        assertThat(refused.refusal().reason()).isEqualTo(AuthorityRefusal.Reason.ACCOUNT_AUTHORITY_NARROWED);
        assertThat(statusOf(turn)).isEqualTo(ConversationTurn.Status.FAILED);
    }

    @Test
    void shouldLetAQuestionGoOnWhenAColleagueLeaves() {
        long colleague = colleague();
        ConversationTurn turn = runningTurn();

        leave(colleague);

        assertThatCode(() -> authority.require(fence(turn), AuthorityBoundary.CONTEXT_READ))
                .doesNotThrowAnyException();
        assertThat(statusOf(turn)).isEqualTo(ConversationTurn.Status.RUNNING);
    }

    @Test
    void shouldEndAQuestionWhoseAskerLeftAndCameBackAndAnswerTheirNextOne() {
        ConversationTurn before = runningTurn();

        leave(asker);
        comeBack(asker);

        assertThatThrownBy(() -> authority.require(fence(before), AuthorityBoundary.CONTEXT_READ))
                .isInstanceOf(AuthorityRefusedException.class);
        assertThat(statusOf(before)).isEqualTo(ConversationTurn.Status.FAILED);

        ConversationTurn after = runningTurn();
        assertThatCode(() -> authority.require(fence(after), AuthorityBoundary.CONTEXT_READ))
                .doesNotThrowAnyException();
    }

    /** A claim joins two accounts, and the asker takes over the memberships of the other one. */
    @Test
    void shouldEndAQuestionWhenItsAskerTakesOverAMembershipThatEndedAfterIt() {
        long joined = colleague();
        ConversationTurn turn = runningTurn();
        leave(joined);

        transactions.executeWithoutResult(status -> workspaceMembershipRepository.absorbAccount(asker, joined));

        assertThatThrownBy(() -> authority.require(fence(turn), AuthorityBoundary.CONTEXT_READ))
                .isInstanceOf(AuthorityRefusedException.class);
        assertThat(statusOf(turn)).isEqualTo(ConversationTurn.Status.FAILED);
    }

    @Test
    void shouldEndAQuestionWhenItsWorkspaceIsPaused() {
        ConversationTurn turn = runningTurn();

        jdbc.update("UPDATE workspace SET status = 'SUSPENDED' WHERE id = ?", workspace.getId());

        assertThatThrownBy(() -> authority.require(fence(turn), AuthorityBoundary.CONTEXT_READ))
                .isInstanceOf(AuthorityRefusedException.class);
        assertThat(statusOf(turn)).isEqualTo(ConversationTurn.Status.FAILED);
    }

    @Test
    void shouldLetAQuestionGoOnWhenItsWorkspaceWasPausedAndIsActiveAgain() {
        ConversationTurn turn = runningTurn();

        jdbc.update("UPDATE workspace SET status = 'SUSPENDED' WHERE id = ?", workspace.getId());
        jdbc.update("UPDATE workspace SET status = 'ACTIVE' WHERE id = ?", workspace.getId());

        assertThatCode(() -> authority.require(fence(turn), AuthorityBoundary.CONTEXT_READ))
                .doesNotThrowAnyException();
        assertThat(statusOf(turn)).isEqualTo(ConversationTurn.Status.RUNNING);
    }

    /** Whether the asker can open the conversation once their question ended, and so read why it did. */
    private enum Reader {
        OPENS_THE_CONVERSATION,
        /** The workspace does not exist for them, as for every person who is no member. */
        FINDS_NO_WORKSPACE,
        /** The sign-in page tells them the state of their account, so no sentence of the question reaches them. */
        CANNOT_SIGN_IN
    }

    /**
     * Every cause that ends a running question. {@code change} takes the workspace and the asker. Practices that are off
     * are no cause: a question is no review.
     */
    private enum EndsAQuestion {
        PAUSED("UPDATE workspace SET status = 'SUSPENDED' WHERE id = %1$d", Reader.FINDS_NO_WORKSPACE),
        CLOSING(
                "UPDATE workspace SET status = 'SUSPENDED', closing_at = now() WHERE id = %1$d",
                Reader.FINDS_NO_WORKSPACE),
        WORKSPACE_REMOVED("UPDATE workspace SET status = 'PURGED' WHERE id = %1$d", Reader.FINDS_NO_WORKSPACE),
        LEFT(
                "UPDATE membership SET left_at = now() WHERE workspace_id = %1$d AND account_id = %2$d",
                Reader.FINDS_NO_WORKSPACE),
        MEMBERSHIP_REMOVED(
                "DELETE FROM membership WHERE workspace_id = %1$d AND account_id = %2$d", Reader.FINDS_NO_WORKSPACE),
        LEFT_AND_CAME_BACK(
                "UPDATE membership SET left_at = now() WHERE workspace_id = %1$d AND account_id = %2$d",
                Reader.OPENS_THE_CONVERSATION),
        CHOSE_NO_AI(
                "UPDATE account SET ai_choice = 'NO_AI', ai_choice_at = now() WHERE id = %2$d",
                Reader.OPENS_THE_CONVERSATION),
        CLEARED_THE_AI_CHOICE(
                "UPDATE account SET ai_choice = NULL, ai_choice_at = NULL WHERE id = %2$d",
                Reader.OPENS_THE_CONVERSATION),
        BLOCKED("UPDATE account SET status = 'BLOCKED' WHERE id = %2$d", Reader.CANNOT_SIGN_IN),
        BEING_REMOVED("UPDATE account SET status = 'DELETING' WHERE id = %2$d", Reader.CANNOT_SIGN_IN);

        private final String change;
        private final Reader reader;

        EndsAQuestion(String change, Reader reader) {
            this.change = change;
            this.reader = reader;
        }
    }

    /** One sentence for all causes, because some are private to the asker and a conversation can have other readers. */
    @ParameterizedTest
    @EnumSource
    void shouldEndAQuestionWithOneSentenceThatIsTrueForEveryCause(EndsAQuestion cause) {
        User mentor = persistUser("mentor");
        ensureMembership(workspace, mentor, Membership.WorkspaceRole.MEMBER);
        long account = accountId(mentor);
        signInAndChooseCloud(account);
        ConversationTurn turn = runningTurn(conversations.findOrCreateMain(workspace.getId(), account));

        jdbc.update(cause.change.formatted(workspace.getId(), account));
        if (cause == EndsAQuestion.LEFT_AND_CAME_BACK) comeBack(account);

        assertThatThrownBy(() -> authority.require(fence(turn), AuthorityBoundary.CONTEXT_READ))
                .isInstanceOf(AuthorityRefusedException.class);
        ConversationTurn ended = turnRepository.findById(turn.getId()).orElseThrow();
        assertThat(ended.getStatus()).isEqualTo(ConversationTurn.Status.FAILED);
        assertThat(ended.getError())
                .isEqualTo("Something changed while Hephaestus replied, so it stopped."
                        + " Ask again to see if it can answer now.");
        switch (cause.reader) {
            case OPENS_THE_CONVERSATION ->
                openedConversation().expectStatus().isOk().expectBody(Void.class);
            case FINDS_NO_WORKSPACE ->
                openedConversation().expectStatus().isNotFound().expectBody(Void.class);
            case CANNOT_SIGN_IN -> {}
        }
    }

    /** Signs in as the user with the login {@code mentor}. */
    private WebTestClient.ResponseSpec openedConversation() {
        return client.get()
                .uri("/workspaces/{slug}/conversation", workspace.getWorkspaceSlug())
                .headers(headers -> headers.setBearerAuth("mock-jwt-token-for-mentor-user"))
                .exchange();
    }

    /** No read of a running question rests on the asker's role, and each staff read asks for the role of now. */
    @Test
    void shouldLetTheQuestionOfAFormerAdminGoOnAndRefuseTheirNextStaffRead() {
        User admin = persistUser("mentor");
        ensureMembership(workspace, admin, Membership.WorkspaceRole.ADMIN);
        long account = accountId(admin);
        signInAndChooseCloud(account);
        ConversationTurn turn = runningTurn(conversations.findOrCreateMain(workspace.getId(), account));
        staffReadOfReviews().expectStatus().isOk().expectBody(Void.class);

        jdbc.update(
                "UPDATE membership SET role = 'MEMBER' WHERE workspace_id = ? AND account_id = ?",
                workspace.getId(),
                account);

        assertThatCode(() -> authority.require(fence(turn), AuthorityBoundary.CONTEXT_READ))
                .doesNotThrowAnyException();
        assertThat(statusOf(turn)).isEqualTo(ConversationTurn.Status.RUNNING);
        staffReadOfReviews().expectStatus().isForbidden().expectBody(Void.class);
    }

    /** Signs in as the user with the login {@code mentor}, who has no instance role. */
    private WebTestClient.ResponseSpec staffReadOfReviews() {
        return client.get()
                .uri("/workspaces/{slug}/practices/reviews/results", workspace.getWorkspaceSlug())
                .headers(headers -> headers.setBearerAuth("mock-jwt-token-for-mentor-user"))
                .exchange();
    }

    @Test
    void shouldRefuseAQuestionWhoseOwnerLeftBeforeItsRunWasStamped() {
        jdbc.update(
                "UPDATE membership SET left_at = now() WHERE workspace_id = ? AND account_id = ?",
                workspace.getId(),
                asker);

        assertThatThrownBy(() -> runningTurn()).isInstanceOf(EntityNotFoundException.class);
        assertThat(questions()).isZero();
    }

    /**
     * The leave has its time and waits for the account that the question holds, so a question stored now would have a
     * later time than the leave, and it would go on after its asker came back.
     */
    @Test
    void shouldStoreNoQuestionWhileItsAskersLeaveWaitsForIt() {
        var leave = Objects.requireNonNull(transactions.execute(status -> {
            jdbc.queryForList("SELECT id FROM account WHERE id = ? FOR SHARE", asker);
            var leaving = CompletableFuture.runAsync(() -> leave(asker));
            // Only this thread uses the session that holds the account.
            await().atMost(Duration.ofSeconds(10)).pollInSameThread().until(() -> {
                jdbc.execute("SELECT pg_stat_clear_snapshot()");
                return jdbc.queryForObject(
                        "SELECT EXISTS (SELECT FROM pg_stat_activity WHERE pg_backend_pid() = ANY(pg_blocking_pids(pid)))",
                        Boolean.class);
            });
            assertThatThrownBy(() -> ask(conversation)).isInstanceOf(CannotAcquireLockException.class);
            status.setRollbackOnly();
            return leaving;
        }));
        leave.join();

        assertThat(questions()).isZero();
        assertThatThrownBy(() -> ask(conversation)).isInstanceOf(EntityNotFoundException.class);
    }

    /** An edit of the workspace, such as a changed setting, does not stop a question. */
    @Test
    void shouldStoreAQuestionWhileItsWorkspaceIsEdited() throws Exception {
        var editing = HeldTransaction.holdIn(
                transactions,
                jdbc,
                () -> jdbc.queryForList("SELECT id FROM workspace WHERE id = ? FOR NO KEY UPDATE", workspace.getId()));

        var asked = CompletableFuture.supplyAsync(() -> ask(conversation));
        editing.commitAfter(asked, () -> assertThat(asked).isCompleted());
    }

    @Test
    void shouldLetTheContextReadPassWhenAuthorityOnlyWidened() {
        ConversationTurn turn = runningTurn();
        User joining =
                persistUser("fence-joining-" + UUID.randomUUID().toString().substring(0, 8));
        ensureMembership(workspace, joining, Membership.WorkspaceRole.MEMBER);
        jdbc.update(
                "UPDATE membership SET role = 'ADMIN' WHERE workspace_id = ? AND account_id = ?",
                workspace.getId(),
                asker);

        assertThatCode(() -> authority.require(fence(turn), AuthorityBoundary.CONTEXT_READ))
                .doesNotThrowAnyException();
        assertThat(turnRepository.findById(turn.getId()).orElseThrow().getStatus())
                .isEqualTo(ConversationTurn.Status.RUNNING);
    }

    @Test
    void shouldRaiseTheGenerationWhenAMemberLosesARole() {
        jdbc.update(
                "UPDATE membership SET role = 'ADMIN' WHERE workspace_id = ? AND account_id = ?",
                workspace.getId(),
                asker);
        long before = generation();

        jdbc.update(
                "UPDATE membership SET role = 'MEMBER' WHERE workspace_id = ? AND account_id = ?",
                workspace.getId(),
                asker);

        assertThat(generation()).isEqualTo(before + 1);
    }

    @Test
    void shouldRaiseTheGenerationWhenAMemberLeaves() {
        long before = generation();

        jdbc.update(
                "UPDATE membership SET left_at = now() WHERE workspace_id = ? AND account_id = ?",
                workspace.getId(),
                asker);

        assertThat(generation()).isEqualTo(before + 1);
    }

    @Test
    void shouldRefuseToChangeARunsStamp() {
        AgentRunFence fence = fence(runningTurn());

        assertThatCode(() -> jdbc.update(
                        "UPDATE agent_run SET authorization_stamp = '{\"workspace\": 99}' WHERE id = ? AND workspace_id = ?",
                        fence.runId(),
                        workspace.getId()))
                .hasMessageContaining("work keeps the authorization stamp it was requested under");
    }

    @ParameterizedTest
    @ValueSource(
            strings = {
                "{}",
                "[]",
                "{\"workspace\": null}",
                "{\"workspace\": \"1\"}",
                "{\"workspace\": 1.5}",
                "{\"workspace\": -1}",
                "{\"workspace\": 9223372036854775808}"
            })
    void shouldRefuseAStampWithoutAWholeWorkspaceGeneration(String stamp) {
        assertThatThrownBy(() -> jdbc.update(
                        "INSERT INTO agent_run(id, workspace_id, kind, band, concurrency_key, state, attempt, lease_epoch,"
                                + " available_at, created_at, authorization_stamp)"
                                + " VALUES (?, ?, 'TURN', 'INTERACTIVE', ?, 'QUEUED', 0, 0, now(), now(), CAST(? AS jsonb))",
                        UUID.randomUUID(),
                        workspace.getId(),
                        "conversation:" + UUID.randomUUID(),
                        stamp))
                .hasMessageContaining("ck_agent_run_authorization_stamp");
    }

    @Test
    void shouldAcceptTheLargestWorkspaceGeneration() {
        assertThatCode(() -> jdbc.update(
                        "INSERT INTO agent_run(id, workspace_id, kind, band, concurrency_key, state, attempt, lease_epoch,"
                                + " available_at, created_at, authorization_stamp)"
                                + " VALUES (?, ?, 'TURN', 'INTERACTIVE', ?, 'QUEUED', 0, 0, now(), now(),"
                                + " '{\"workspace\": 9223372036854775807}')",
                        UUID.randomUUID(),
                        workspace.getId(),
                        "conversation:" + UUID.randomUUID()))
                .doesNotThrowAnyException();
    }

    private long generation() {
        return Objects.requireNonNull(jdbc.queryForObject(
                "SELECT authority_generation FROM workspace WHERE id = ?", Long.class, workspace.getId()));
    }

    private long colleague() {
        User user =
                persistUser("fence-colleague-" + UUID.randomUUID().toString().substring(0, 8));
        ensureMembership(workspace, user, Membership.WorkspaceRole.MEMBER);
        long account = accountId(user);
        signInAndChooseCloud(account);
        return account;
    }

    private void signInAndChooseCloud(long account) {
        jdbc.update(
                "UPDATE account SET status = 'ACTIVE', ai_choice = 'CLOUD', ai_choice_at = now() WHERE id = ?",
                account);
    }

    private void leave(long account) {
        jdbc.update(
                "UPDATE membership SET left_at = now() WHERE workspace_id = ? AND account_id = ?",
                workspace.getId(),
                account);
    }

    private void comeBack(long account) {
        jdbc.update(
                "UPDATE membership SET left_at = NULL WHERE workspace_id = ? AND account_id = ?",
                workspace.getId(),
                account);
    }

    private ConversationTurn.Status statusOf(ConversationTurn turn) {
        return turnRepository.findById(turn.getId()).orElseThrow().getStatus();
    }

    /** A question of the member, whose turn a sandbox holds now. */
    private ConversationTurn runningTurn() {
        return runningTurn(conversation);
    }

    private ConversationTurn runningTurn(Conversation asked) {
        return claims.claim(ask(asked));
    }

    private ConversationTurn ask(Conversation asked) {
        return turns.submit(
                        workspace.getId(),
                        asked.getId(),
                        new ConversationTurnService.Question(
                                ConversationTurn.Surface.APP,
                                "What changed?",
                                UUID.randomUUID().toString(),
                                null,
                                null))
                .turn();
    }

    private long questions() {
        return Objects.requireNonNull(jdbc.queryForObject(
                "SELECT count(*) FROM conversation_turn WHERE workspace_id = ? AND conversation_id = ?",
                Long.class,
                workspace.getId(),
                conversation.getId()));
    }

    private AgentRunFence fence(ConversationTurn turn) {
        return new AgentRunFence(Objects.requireNonNull(turn.getRunId()), workspace.getId(), turn.getAttempt());
    }
}

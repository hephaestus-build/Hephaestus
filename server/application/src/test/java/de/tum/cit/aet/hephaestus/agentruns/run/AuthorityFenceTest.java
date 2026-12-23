package de.tum.cit.aet.hephaestus.agentruns.run;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.assertj.core.api.Assertions.catchThrowableOfType;

import de.tum.cit.aet.hephaestus.mentor.conversation.Conversation;
import de.tum.cit.aet.hephaestus.mentor.conversation.ConversationService;
import de.tum.cit.aet.hephaestus.mentor.conversation.ConversationTurn;
import de.tum.cit.aet.hephaestus.mentor.conversation.ConversationTurnClaims;
import de.tum.cit.aet.hephaestus.mentor.conversation.ConversationTurnRepository;
import de.tum.cit.aet.hephaestus.mentor.conversation.ConversationTurnService;
import de.tum.cit.aet.hephaestus.mentor.conversation.turn.ConversationTurnCompletion;
import de.tum.cit.aet.hephaestus.platform.errors.EntityNotFoundException;
import de.tum.cit.aet.hephaestus.work.scm.domain.user.User;
import de.tum.cit.aet.hephaestus.workspaces.AbstractWorkspaceIntegrationTest;
import de.tum.cit.aet.hephaestus.workspaces.AccountType;
import de.tum.cit.aet.hephaestus.workspaces.Membership;
import de.tum.cit.aet.hephaestus.workspaces.MembershipRepository;
import de.tum.cit.aet.hephaestus.workspaces.Workspace;
import de.tum.cit.aet.hephaestus.workspaces.authority.AuthorityBoundary;
import de.tum.cit.aet.hephaestus.workspaces.authority.AuthorityRefusal;
import de.tum.cit.aet.hephaestus.workspaces.authority.AuthorityRefusedException;
import java.util.List;
import java.util.Objects;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * The authorization recheck (ADR 0134): when the asker of a run leaves the workspace or loses a role there, or the
 * workspace leaves active, the run's next boundary refuses with its reason, and the run ends with its domain row. The
 * same change of another member lets the run go on. Each boundary has its case.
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
    private MembershipRepository memberships;

    @Autowired
    private TransactionTemplate transactions;

    @Autowired
    private JdbcTemplate jdbc;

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

    /** What ends the authority of one member, and what brings the member back before anything checked again. */
    enum Narrowing {
        LEFT("UPDATE membership SET left_at = now() WHERE workspace_id = ? AND account_id = ?"),
        LEFT_AND_REJOINED(
                "UPDATE membership SET left_at = now() WHERE workspace_id = ? AND account_id = ?",
                "UPDATE membership SET left_at = NULL WHERE workspace_id = ? AND account_id = ?"),
        LOST_A_ROLE("UPDATE membership SET role = 'MEMBER' WHERE workspace_id = ? AND account_id = ?"),
        LOST_A_ROLE_AND_GOT_IT_BACK(
                "UPDATE membership SET role = 'MEMBER' WHERE workspace_id = ? AND account_id = ?",
                "UPDATE membership SET role = 'ADMIN' WHERE workspace_id = ? AND account_id = ?"),
        DELETED("DELETE FROM membership WHERE workspace_id = ? AND account_id = ?"),
        DELETED_AND_ADDED(
                "DELETE FROM membership WHERE workspace_id = ? AND account_id = ?",
                "INSERT INTO membership(workspace_id, account_id, role) VALUES (?, ?, 'ADMIN')");

        @SuppressWarnings("ImmutableEnumChecker") // assigned once from an unmodifiable List.of
        private final List<String> writes;

        Narrowing(String... writes) {
            this.writes = List.of(writes);
        }
    }

    @ParameterizedTest
    @EnumSource
    void shouldRefuseTheQuestionOfAMemberWhoseOwnMembershipNarrowed(Narrowing narrowing) {
        promote(asker);
        AgentRunFence fence = fence(runningTurn());

        narrow(asker, narrowing);

        assertRefused(fence);
    }

    @Test
    void shouldRefuseTheQuestionOfAMemberWhoLeftAndCameBackBeforeAColleagueLeft() {
        promote(asker);
        AgentRunFence fence = fence(runningTurn());

        narrow(asker, Narrowing.LEFT_AND_REJOINED);
        narrow(colleague(), Narrowing.LEFT);

        assertRefused(fence);
    }

    @ParameterizedTest
    @EnumSource
    void shouldLetAQuestionGoOnWhenTheMembershipOfAColleagueNarrowed(Narrowing narrowing) {
        long colleague = colleague();
        ConversationTurn turn = runningTurn();

        narrow(colleague, narrowing);

        for (AuthorityBoundary boundary : AuthorityBoundary.values())
            assertThatCode(() -> authority.require(fence(turn), boundary)).doesNotThrowAnyException();
        assertThat(turnRepository.findById(turn.getId()).orElseThrow().getStatus())
                .isEqualTo(ConversationTurn.Status.RUNNING);
    }

    /** A claim merges the memberships of two accounts, and moves the work of the absorbed one to the other. */
    @Test
    void shouldRefuseTheQuestionOfAnAccountThatAbsorbedAMembershipWhichNarrowedAfterTheQuestion() {
        long absorbed = colleague();
        AgentRunFence fence = fence(runningTurn());
        narrow(absorbed, Narrowing.LEFT_AND_REJOINED);

        transactions.executeWithoutResult(status -> memberships.absorbAccount(asker, absorbed));

        assertRefused(fence);
    }

    /** The stamp counts from the request: an earlier leave of the asker does not end what they ask after they rejoined. */
    @Test
    void shouldLetAQuestionGoOnWhenTheAskerRejoinedBeforeTheyAskedAndAColleagueLeavesNow() {
        long colleague = colleague();
        promote(asker);
        narrow(asker, Narrowing.LEFT_AND_REJOINED);
        AgentRunFence fence = fence(runningTurn());

        narrow(colleague, Narrowing.LEFT);

        assertThatCode(() -> authority.require(fence, AuthorityBoundary.CONTEXT_READ))
                .doesNotThrowAnyException();
    }

    @Test
    void shouldRefuseEveryQuestionOfAWorkspaceThatWasSuspendedAndResumed() {
        AgentRunFence fence = fence(runningTurn());

        jdbc.update("UPDATE workspace SET status = 'SUSPENDED' WHERE id = ?", workspace.getId());
        jdbc.update("UPDATE workspace SET status = 'ACTIVE' WHERE id = ?", workspace.getId());

        assertRefused(fence);
    }

    /** Every boundary refuses. The last call also ends the run, so the others only check. */
    private void assertRefused(AgentRunFence fence) {
        for (AuthorityBoundary boundary : AuthorityBoundary.values()) {
            var refused = catchThrowableOfType(AuthorityRefusedException.class, () -> authority.check(fence, boundary));
            assertThat(refused).as("refused at %s", boundary).isNotNull();
            assertThat(refused.refusal())
                    .isEqualTo(new AuthorityRefusal(boundary, AuthorityRefusal.Reason.WORKSPACE_AUTHORITY_NARROWED));
        }
        assertThatThrownBy(() -> authority.require(fence, AuthorityBoundary.CONTEXT_READ))
                .isInstanceOf(AuthorityRefusedException.class);
        assertThat(jdbc.queryForObject(
                        "SELECT state || '/' || stop_reason FROM agent_run WHERE id = ? AND workspace_id = ?",
                        String.class,
                        fence.runId(),
                        workspace.getId()))
                .isEqualTo("ENDED/AUTHORITY_CHANGED");
    }

    private void narrow(long account, Narrowing narrowing) {
        for (String write : narrowing.writes)
            assertThat(jdbc.update(write, workspace.getId(), account)).isEqualTo(1);
    }

    private void promote(long account) {
        jdbc.update(
                "UPDATE membership SET role = 'ADMIN' WHERE workspace_id = ? AND account_id = ?",
                workspace.getId(),
                account);
    }

    /** Another admin of the workspace. */
    private long colleague() {
        User colleague =
                persistUser("fence-colleague-" + UUID.randomUUID().toString().substring(0, 8));
        ensureMembership(workspace, colleague, Membership.WorkspaceRole.ADMIN);
        return accountId(colleague);
    }

    @Test
    void shouldRefuseAQuestionWhoseOwnerLeftBeforeItsRunWasStamped() {
        jdbc.update(
                "UPDATE membership SET left_at = now() WHERE workspace_id = ? AND account_id = ?",
                workspace.getId(),
                asker);

        assertThatThrownBy(() -> runningTurn()).isInstanceOf(EntityNotFoundException.class);
        assertThat(jdbc.queryForObject(
                        "SELECT count(*) FROM conversation_turn WHERE workspace_id = ? AND conversation_id = ?",
                        Long.class,
                        workspace.getId(),
                        conversation.getId()))
                .isZero();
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

    /** A question of the member, whose turn a sandbox holds now. */
    private ConversationTurn runningTurn() {
        ConversationTurn queued = turns.submit(
                        workspace.getId(),
                        conversation.getId(),
                        new ConversationTurnService.Question(
                                ConversationTurn.Surface.APP,
                                "What changed?",
                                UUID.randomUUID().toString(),
                                null,
                                null))
                .turn();
        return claims.claim(queued);
    }

    private AgentRunFence fence(ConversationTurn turn) {
        return new AgentRunFence(Objects.requireNonNull(turn.getRunId()), workspace.getId(), turn.getAttempt());
    }
}

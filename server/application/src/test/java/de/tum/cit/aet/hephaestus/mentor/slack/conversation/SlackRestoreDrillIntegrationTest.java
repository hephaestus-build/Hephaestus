package de.tum.cit.aet.hephaestus.mentor.slack.conversation;

import static de.tum.cit.aet.hephaestus.testconfig.SlackPostTestSupport.admittedPost;
import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.slack.api.model.Message;
import de.tum.cit.aet.hephaestus.connections.provider.ConnectionPurpose;
import de.tum.cit.aet.hephaestus.delivery.action.ActionExecutor;
import de.tum.cit.aet.hephaestus.delivery.action.ActionResult;
import de.tum.cit.aet.hephaestus.delivery.action.ActionTestSupport;
import de.tum.cit.aet.hephaestus.delivery.action.DeliveryKeys;
import de.tum.cit.aet.hephaestus.delivery.action.DeliveryKeys.Kind;
import de.tum.cit.aet.hephaestus.delivery.action.DeliveryKeys.SlackKind;
import de.tum.cit.aet.hephaestus.delivery.action.DeliveryKeys.SlackPayload;
import de.tum.cit.aet.hephaestus.delivery.action.RestoreBarrier;
import de.tum.cit.aet.hephaestus.delivery.action.RestoreBarrierReport;
import de.tum.cit.aet.hephaestus.delivery.action.RestoreChecks;
import de.tum.cit.aet.hephaestus.delivery.egress.OutboundEgressGuard;
import de.tum.cit.aet.hephaestus.mentor.conversation.Conversation;
import de.tum.cit.aet.hephaestus.mentor.conversation.ConversationEntry;
import de.tum.cit.aet.hephaestus.mentor.conversation.ConversationLedgerFixtures;
import de.tum.cit.aet.hephaestus.mentor.conversation.ConversationService;
import de.tum.cit.aet.hephaestus.mentor.conversation.ConversationSlackMessages;
import de.tum.cit.aet.hephaestus.mentor.conversation.ConversationSlackReplies;
import de.tum.cit.aet.hephaestus.mentor.conversation.ConversationTurn;
import de.tum.cit.aet.hephaestus.mentor.conversation.ConversationTurnClaims;
import de.tum.cit.aet.hephaestus.mentor.conversation.ConversationTurnService;
import de.tum.cit.aet.hephaestus.mentor.conversation.turn.ConversationTurnCompletion;
import de.tum.cit.aet.hephaestus.mentor.slack.messaging.SlackMessageService;
import de.tum.cit.aet.hephaestus.mentor.slack.messaging.SlackSendException;
import de.tum.cit.aet.hephaestus.operations.settings.InstanceSettingsService;
import de.tum.cit.aet.hephaestus.platform.web.EntityTagPrecondition;
import de.tum.cit.aet.hephaestus.testconfig.DrillSummary;
import de.tum.cit.aet.hephaestus.testconfig.Unique;
import de.tum.cit.aet.hephaestus.workspaces.AbstractWorkspaceIntegrationTest;
import de.tum.cit.aet.hephaestus.workspaces.AccountType;
import de.tum.cit.aet.hephaestus.workspaces.ModelLinkHosts;
import de.tum.cit.aet.hephaestus.workspaces.spi.WorkspaceSummaryQuery;
import java.sql.Timestamp;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;
import java.util.function.Predicate;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.RegisterExtension;
import org.junit.jupiter.api.parallel.Isolated;
import org.mockito.stubbing.OngoingStubbing;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.support.StaticListableBeanFactory;
import org.springframework.context.ApplicationContext;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.support.TransactionTemplate;
import tools.jackson.databind.ObjectMapper;

/** Exercises the restore barrier and Slack reply settlement with a test-owned Slack client. */
@Isolated("the instance has one restore barrier")
class SlackRestoreDrillIntegrationTest extends AbstractWorkspaceIntegrationTest {
    private static final String DM = "D9";
    private static final String SOURCE_TS = "100.1";
    private static final String POST_TS = "200.1";

    @RegisterExtension
    static final DrillSummary SUMMARY = new DrillSummary("restore-drill-slack");

    @Autowired
    private ApplicationContext context;

    @Autowired
    private ConversationService conversations;

    @Autowired
    private ConversationTurnService turns;

    @Autowired
    private ConversationTurnClaims claims;

    @Autowired
    private ConversationTurnCompletion completion;

    @Autowired
    private ConversationSlackMessages messages;

    @Autowired
    private ConversationSlackReplies replies;

    @Autowired
    private ModelLinkHosts linkHosts;

    @Autowired
    private ObjectMapper mapper;

    @Autowired
    private WorkspaceSummaryQuery workspaceSummaries;

    @Autowired
    private OutboundEgressGuard guard;

    @Autowired
    private RestoreBarrier barrier;

    @Autowired
    private JdbcTemplate jdbc;

    @Autowired
    private InstanceSettingsService settings;

    @Autowired
    private TransactionTemplate transactions;

    private final SlackMessageService slack = mock();
    private final String team = "T" + Unique.id();
    private final String source = "slack:" + team + ":" + DM + ":" + SOURCE_TS;
    private long workspace;
    private Conversation main;
    private RestoreDrillRepository rows;
    private SlackPostAdapter adapter;
    private ActionExecutor executor;
    private boolean silentBefore;

    @BeforeEach
    void setUp() {
        // The baseline engages Silent Mode, and the egress guard refuses a post under it even after the lift.
        silentBefore = settings.isSilentModeEngaged();
        setSilentMode(false);
        rows = new RestoreDrillRepository(jdbc);
        var developer = persistUser("slack-restore-drill");
        workspace = createWorkspace("slack-restore", "Slack", "slack-restore", AccountType.ORG, developer)
                .getId();
        main = conversations.findOrCreateMain(workspace, accountId(developer));
        conversations.bindSlackIdentity(workspace, main.getId(), team, "U1", DM);
        var beans = new StaticListableBeanFactory(Map.of("slack", slack));
        adapter = new SlackPostAdapter(
                beans.getBeanProvider(SlackMessageService.class),
                replies,
                messages,
                completion,
                linkHosts,
                mapper,
                workspaceSummaries,
                guard,
                context.getBean(SlackReplyRemoval.class));
        executor = ActionTestSupport.withAdapter(context, adapter);
    }

    @AfterEach
    void lowerTheBarrier() {
        rows.clearBarrier();
        setSilentMode(silentBefore);
    }

    private void setSilentMode(boolean engaged) {
        var current = settings.get();
        if (current.isSilentModeEngaged() != engaged)
            settings.updateSilentMode(
                    engaged,
                    engaged ? "slack restore drill" : null,
                    null,
                    EntityTagPrecondition.parse("\"" + current.getVersion() + "\""));
    }

    /** Case 19: Slack accepted the reply in the lost interval. */
    @Test
    void shouldEndAReplyWithoutPostingAgainWhenSlackHoldsIt() {
        var asked = answered();
        UUID id = action(asked);
        var checks = raiseBarrier();
        historyWithReply();

        checks.runDue();
        checks.runDue();

        assertThat(rows.action(id))
                .containsEntry("state", "DONE")
                .containsEntry("restore_outcome", "FOUND")
                .containsEntry(
                        "readback_ref", mapper.writeValueAsString(new SlackPostAdapter.Receipt(DM, POST_TS, null)))
                .containsEntry("attempts", 0);
        assertThat(replies.delivery(workspace, key(asked))).isEqualTo(ConversationEntry.SlackDelivery.DELIVERED);
        assertThat(rows.replyDestination(asked.question().getId()))
                .containsEntry("slack_post_team_id", team)
                .containsEntry("slack_post_channel_id", DM);
        assertThat(barrier.isUp()).isFalse();
        assertThat(executor.runNow(id)).isEmpty();
        verify(slack, never()).postAdmitted(anyLong(), any(), any());
    }

    /** Case 20: the reply still needs to go out, once the barrier lifts. */
    @Test
    void shouldPostAReplyOnceAfterTheLiftWhenSlackProvesItAbsent() {
        var asked = answered();
        UUID id = action(asked);
        var checks = raiseBarrier();
        history().thenReturn(new SlackMessageService.Matches(List.of(), false));
        when(slack.postAdmitted(eq(workspace), any(), any()))
                .thenAnswer(admittedPost(invocation -> new SlackMessageService.Posted(DM, POST_TS)));

        checks.runDue();

        assertThat(rows.action(id))
                .containsEntry("state", "ADMITTED")
                .containsEntry("restore_outcome", "ABSENT")
                .containsEntry("attempts", 0);
        assertThat(barrier.isUp()).isTrue();
        assertThat(executor.runNow(id)).isEmpty();
        verify(slack, never()).postAdmitted(anyLong(), any(), any());

        checks.runDue();

        assertThat(barrier.isUp()).isFalse();
        assertThat(executor.runNow(id))
                .hasValueSatisfying(result -> assertThat(result).isInstanceOf(ActionResult.Done.class));
        assertThat(executor.runNow(id)).isEmpty();
        assertThat(rows.action(id))
                .containsEntry("state", "DONE")
                .containsEntry("restore_outcome", "ABSENT")
                .containsEntry("attempts", 1);
        verify(slack).postAdmitted(eq(workspace), any(), any());
    }

    /** A recovery leaves Silent Mode on, and the barrier can lift before an admin turns it off. */
    @Test
    void shouldWithholdAnAbsentReplyForGoodWhenTheBarrierLiftsUnderSilentMode() {
        var asked = answered();
        UUID id = action(asked);
        var checks = raiseBarrier();
        history().thenReturn(new SlackMessageService.Matches(List.of(), false));
        when(slack.postAdmitted(eq(workspace), any(), any()))
                .thenThrow(new SlackSendException(workspace, DM, "silent_mode_engaged"));
        setSilentMode(true);

        checks.runDue();
        checks.runDue();
        assertThat(barrier.isUp()).isFalse();

        assertThat(executor.runNow(id))
                .hasValueSatisfying(result -> assertThat(result).isInstanceOf(ActionResult.Cancelled.class));
        assertThat(rows.action(id)).containsEntry("state", "CANCELLED").containsEntry("restore_outcome", "ABSENT");
        setSilentMode(false);
        assertThat(executor.runNow(id)).isEmpty();
        verify(slack, times(1)).postAdmitted(eq(workspace), any(), any());
    }

    /** Case 21: a question kept by the restore is answered again while sends are held. */
    @Test
    void shouldFindTheEarlierReplyWhenTheAnswerEnqueuesWhileTheBarrierIsUp() {
        var checks = raiseBarrier();
        var asked = answered();
        UUID id = action(asked);
        assertThat(rows.action(id)).containsEntry("restore_outcome", "PENDING");
        historyWithReply();

        checks.runDue();

        assertThat(rows.action(id))
                .containsEntry("state", "DONE")
                .containsEntry("restore_outcome", "FOUND")
                .containsEntry("attempts", 0);
        verify(slack, never()).postAdmitted(anyLong(), any(), any());
    }

    /** The restore lost the question and its local id. Slack kept the reply to its source timestamp. */
    @Test
    void shouldFindOneAnswerWhenTheQuestionIsIngestedAgainAfterTheLift() {
        var lost = Objects.requireNonNull(transactions.execute(status -> {
            var original = submit();
            status.setRollbackOnly();
            return original.question().getId();
        }));
        historyWithReply();
        var checks = raiseBarrier();
        checks.runDue();
        assertThat(barrier.isUp()).isFalse();

        var restored = answered();
        assertThat(restored.question().getId()).isNotEqualTo(lost);
        UUID id = action(restored);
        assertThat(rows.action(id)).containsEntry("restore_outcome", "PENDING");
        assertThat(executor.runNow(id)).isEmpty();
        checks.runDue();

        assertThat(rows.action(id))
                .containsEntry("state", "DONE")
                .containsEntry("restore_outcome", "FOUND")
                .containsEntry(
                        "readback_ref", mapper.writeValueAsString(new SlackPostAdapter.Receipt(DM, POST_TS, null)))
                .containsEntry("attempts", 0);
        assertThat(replies.delivery(workspace, key(restored))).isEqualTo(ConversationEntry.SlackDelivery.DELIVERED);
        assertThat(executor.runNow(id)).isEmpty();
        verify(slack, never()).postAdmitted(anyLong(), any(), any());
    }

    @Test
    void shouldStopAnUnreadableSlackCheckAfterTheLiftOnlyUnderANewHold() {
        var checks = raiseBarrier();
        checks.runDue();
        var lifted = context.getBean(RestoreBarrierReport.class).read(null, 1);
        assertThat(lifted.state()).isEqualTo(RestoreBarrierReport.State.LIFTED);
        var previous = Objects.requireNonNull(lifted.heldSince());

        var asked = answered();
        UUID id = action(asked);
        history().thenThrow(new SlackSendException(workspace, DM, "ratelimited"));
        checks.runDue();

        assertThat(rows.action(id))
                .containsEntry("restore_barrier_at", Timestamp.from(previous))
                .containsEntry("restore_outcome", "PENDING")
                .containsEntry("checks", 1);
        assertThat(executor.runNow(id)).isEmpty();
        assertThat(checks.planStop(previous)).isEmpty();

        var held = checks.hold(previous, lifted.liftedAt(), raised -> {}).orElseThrow();
        rows.setAsideOthers(workspace);
        assertThat(held.heldSince()).isAfter(previous);
        assertThat(rows.action(id))
                .containsEntry("restore_barrier_at", Timestamp.from(held.heldSince()))
                .containsEntry("restore_outcome", "PENDING")
                .containsEntry("checks", 0);
        checks.runDue();
        assertThat(rows.action(id)).containsEntry("checks", 1).containsEntry("restore_outcome", "PENDING");
        verify(slack, times(2))
                .readOwnMessages(
                        eq(new SlackMessageService.History(workspace, team, DM, null, SOURCE_TS)),
                        eq(ConnectionPurpose.RESTORE_READBACK),
                        any());
        assertThat(checks.planStop(previous)).isEmpty();
        var plan = checks.planStop(held.heldSince()).orElseThrow();
        assertThat(plan.checks()).contains(id);
        assertThat(checks.stop(plan)).isEqualTo(new RestoreChecks.Stopped(1, 0));

        assertThat(barrier.isUp()).isFalse();
        assertThat(rows.action(id))
                .containsEntry("state", "UNCERTAIN")
                .containsEntry("restore_outcome", "UNPROVEN")
                .containsEntry("restore_reason", "checks-stopped")
                .containsEntry("attempts", 0);
        assertThat(replies.delivery(workspace, key(asked))).isEqualTo(ConversationEntry.SlackDelivery.UNCERTAIN);
        assertThat(executor.runNow(id)).isEmpty();
        verify(slack, never()).postAdmitted(anyLong(), any(), any());
    }

    /** Case 23: an unreadable history spends no send attempt. */
    @Test
    void shouldKeepTheReplyPendingAndTheBarrierUpWhenSlackCannotBeRead() {
        var asked = answered();
        UUID id = action(asked);
        var checks = raiseBarrier();
        history().thenThrow(new SlackSendException(workspace, DM, "ratelimited"));

        checks.runDue();
        checks.runDue();

        assertThat(rows.action(id))
                .containsEntry("state", "ADMITTED")
                .containsEntry("restore_outcome", "PENDING")
                .containsEntry("attempts", 0)
                .containsEntry("checks", 1);
        assertThat(barrier.isUp()).isTrue();
        assertThat(executor.runNow(id)).isEmpty();
        verify(slack, never()).postAdmitted(anyLong(), any(), any());
    }

    private ConversationTurnService.Submission submit() {
        return turns.submit(
                workspace,
                main.getId(),
                new ConversationTurnService.Question(
                        ConversationTurn.Surface.SLACK, "How are my reviews?", source, SOURCE_TS, null));
    }

    private ConversationTurnService.Submission answered() {
        var asked = submit();
        var running = claims.claim(asked.turn());
        completion.end(
                workspace,
                running.getId(),
                running.getAttempt(),
                Objects.requireNonNull(running.getRunId()),
                new ConversationTurnCompletion.Ending(
                        ConversationTurn.Status.DONE,
                        List.of(ConversationLedgerFixtures.answer(
                                ConversationLedgerFixtures.piId(), "Your reviews explain their decisions.")),
                        null,
                        null,
                        null,
                        null));
        return asked;
    }

    private UUID action(ConversationTurnService.Submission asked) {
        return replies.forQuestion(workspace, asked.question().getId()).orElseThrow();
    }

    private static String key(ConversationTurnService.Submission asked) {
        return ConversationSlackReplies.replyKey(asked.question().getId());
    }

    private RestoreChecks raiseBarrier() {
        ActionTestSupport.raiseBarrier(context, adapter);
        rows.setAsideOthers(workspace);
        return ActionTestSupport.restoreChecksWith(context, adapter);
    }

    private OngoingStubbing<SlackMessageService.Matches> history() {
        return when(slack.readOwnMessages(
                eq(new SlackMessageService.History(workspace, team, DM, null, SOURCE_TS)),
                eq(ConnectionPurpose.RESTORE_READBACK),
                any()));
    }

    private void historyWithReply() {
        var posted = new Message();
        posted.setMetadata(SlackConversationPosts.metadata(new SlackPayload(
                SlackKind.ANSWER,
                DeliveryKeys.key(Kind.SLACK, workspace, team, DM, source),
                List.of(SOURCE_TS),
                null)));
        history().thenAnswer(invocation -> {
            Predicate<Message> match = invocation.getArgument(2);
            return new SlackMessageService.Matches(match.test(posted) ? List.of(POST_TS) : List.of(), false);
        });
    }

    /** Gives the drill access to restore state that the outbox hides from action owners. */
    private record RestoreDrillRepository(JdbcTemplate jdbc) {
        Map<String, @Nullable Object> action(UUID id) {
            return jdbc.queryForMap("""
                    SELECT state, restore_barrier_at, restore_outcome, restore_reason, readback_ref, attempts, checks
                    FROM agent_action WHERE id = ?
                    """, id);
        }

        Map<String, @Nullable Object> replyDestination(@Nullable UUID question) {
            return jdbc.queryForMap(
                    "SELECT slack_post_team_id, slack_post_channel_id FROM conversation_entry WHERE id = ?", question);
        }

        /** The barrier marks every live action of the instance, also those that earlier tests left. */
        void setAsideOthers(long workspace) {
            jdbc.update(
                    "UPDATE agent_action SET restore_outcome = 'REPEATS', check_after = NULL"
                            + " WHERE restore_outcome = 'PENDING' AND workspace_id IS DISTINCT FROM ?",
                    workspace);
        }

        void clearBarrier() {
            jdbc.update("UPDATE agent_action SET restore_outcome = NULL, restore_barrier_at = NULL, check_after"
                    + " = NULL, check_leased_until = NULL, check_token = NULL WHERE ended_at IS NULL AND"
                    + " restore_outcome IS NOT NULL");
            jdbc.update("DELETE FROM restore_barrier");
        }
    }
}

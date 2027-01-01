package de.tum.cit.aet.hephaestus.mentoring.integrations.slack.conversation;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.reset;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.slack.api.model.Message;
import de.tum.cit.aet.hephaestus.accounts.auth.domain.Identity;
import de.tum.cit.aet.hephaestus.accounts.auth.domain.IdentityRepository;
import de.tum.cit.aet.hephaestus.accounts.identities.IdentityProvider;
import de.tum.cit.aet.hephaestus.accounts.identities.spi.IdentityProviderType;
import de.tum.cit.aet.hephaestus.accounts.identities.spi.IntegrationKind;
import de.tum.cit.aet.hephaestus.context.commands.action.ActionExecutor;
import de.tum.cit.aet.hephaestus.context.commands.action.ActionTestSupport;
import de.tum.cit.aet.hephaestus.context.commands.action.DeliveryKeys;
import de.tum.cit.aet.hephaestus.context.commands.action.DeliveryKeys.Kind;
import de.tum.cit.aet.hephaestus.context.commands.action.RestoreBarrier;
import de.tum.cit.aet.hephaestus.context.commands.action.RestoreBarrierReport;
import de.tum.cit.aet.hephaestus.context.commands.action.RestoreChecks;
import de.tum.cit.aet.hephaestus.context.connections.connection.ConnectionFixtures;
import de.tum.cit.aet.hephaestus.context.connections.connection.ConnectionRepository;
import de.tum.cit.aet.hephaestus.context.connections.connection.ConnectionState;
import de.tum.cit.aet.hephaestus.context.connections.connection.ReplaceToken;
import de.tum.cit.aet.hephaestus.context.connections.contract.ConnectionPurpose;
import de.tum.cit.aet.hephaestus.context.integrations.slack.connections.SlackConfig;
import de.tum.cit.aet.hephaestus.mentoring.integrations.slack.domain.SlackTs;
import de.tum.cit.aet.hephaestus.mentoring.integrations.slack.messaging.SlackMessageService;
import de.tum.cit.aet.hephaestus.mentoring.integrations.slack.messaging.SlackSendException;
import de.tum.cit.aet.hephaestus.organizations.workspaces.AbstractWorkspaceIntegrationTest;
import de.tum.cit.aet.hephaestus.organizations.workspaces.AccountType;
import de.tum.cit.aet.hephaestus.organizations.workspaces.Membership;
import de.tum.cit.aet.hephaestus.platform.runtime.RuntimeClient;
import de.tum.cit.aet.hephaestus.testconfig.DrillSummary;
import de.tum.cit.aet.hephaestus.testconfig.FixtureSql;
import de.tum.cit.aet.hephaestus.testconfig.SilentModeRows;
import de.tum.cit.aet.hephaestus.testconfig.UnboundEntryPoint;
import java.sql.Timestamp;
import java.time.Instant;
import java.util.ArrayList;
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
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.mockito.stubbing.OngoingStubbing;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.context.ApplicationContext;
import org.springframework.jdbc.core.JdbcTemplate;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

/** Read a fixed Slack notice after a restore without sending a second copy. */
class SlackRestoreDrillIntegrationTest extends AbstractWorkspaceIntegrationTest {
    private static final String TEAM = "TRESTORE";
    private static final String DM = "DRESTORE";
    private static final String POSTED = "1798549999.000100";
    private static final String ANSWER = "answer-1";

    @RegisterExtension
    static final DrillSummary SUMMARY = new DrillSummary("restore-drill-slack");

    @Autowired
    private ApplicationContext context;

    @Autowired
    private SlackNoticeActions notices;

    @Autowired
    private SlackMessageService slack;

    @Autowired
    private RuntimeClient runtime;

    @Autowired
    private RestoreChecks checks;

    @Autowired
    private RestoreBarrier barrier;

    @Autowired
    private ActionExecutor outbox;

    @Autowired
    private ConnectionRepository connections;

    @Autowired
    private ReplaceToken tokens;

    @Autowired
    private IdentityRepository identities;

    @Autowired
    @FixtureSql.Rows
    private JdbcTemplate jdbc;

    @Autowired
    private ObjectMapper mapper;

    /** How the session hears that its answer ended. */
    private final List<String> receipts = new ArrayList<>();

    private String question = "";
    private long workspace;
    private long account;
    private boolean silentBefore;

    @BeforeEach
    void connect() {
        // The baseline engages Silent Mode, and the egress guard refuses a post under it even after the lift.
        silentBefore = SilentModeRows.isOn(fixtureSql);
        // A delivery and a worker do these for their workspace. Only the check of the restore starts without one.
        notices = fixtureSql.asCaller(fixtureSql.asWorkspaceCaller(notices));
        outbox = fixtureSql.asCaller(outbox);
        SilentModeRows.turnOff(fixtureSql);
        var admin = persistUser("slack-restore-admin");
        var space = createWorkspace("slack-restore", "Slack", "slack-restore", AccountType.ORG, admin);
        // This login gets an account that can sign in. An answer goes to no other account.
        var person = persistUser("personal");
        ensureMembership(space, person, Membership.WorkspaceRole.MEMBER);
        workspace = space.getId();
        account = accountId(person);
        question = SlackTs.ofInstant(Instant.now().minusSeconds(30));
        var connection = ConnectionFixtures.slack(workspace, new SlackConfig(TEAM, "UBOT", null, "Slack", null));
        ConnectionFixtures.reachState(connection, ConnectionState.ACTIVE);
        connections.saveAndFlush(connection);
        ConnectionFixtures.storeToken(tokens, connections, workspace, IntegrationKind.SLACK, "xoxb-not-real");
        var provider = gitProviderRepository
                .findByTypeAndServerUrl(IdentityProviderType.SLACK, "https://slack.com")
                .orElseGet(() -> gitProviderRepository.saveAndFlush(
                        new IdentityProvider(IdentityProviderType.SLACK, "https://slack.com")));
        var identity = new Identity();
        identity.setAccount(accountRepository.getReferenceById(account));
        identity.setServerId(Objects.requireNonNull(provider.getId()));
        identity.setProviderUserKey("URESTORE");
        identity.setProviderTeamId(TEAM);
        identity.setLinkedVia(Identity.LinkedVia.ROSTER);
        identities.saveAndFlush(identity);

        when(slack.isConnected(workspace)).thenReturn(true);
        doAnswer(call -> {
                    JsonNode input = call.<JsonNode>getArgument(5).required("body");
                    if (input.required("kind").asString().equals("receipt"))
                        receipts.add(input.required("state").asString());
                    return mapper.readTree("{\"ok\":true,\"value\":{\"position\":1}}");
                })
                .when(runtime)
                .post(anyString(), eq(workspace), anyString(), anyString(), anyString(), any());
    }

    @AfterEach
    void lowerTheBarrier() {
        jdbc.update(
                "UPDATE agent_action SET restore_outcome = NULL, restore_barrier_at = NULL, check_after = NULL,"
                        + " check_leased_until = NULL, check_token = NULL"
                        + " WHERE workspace_id = ? AND restore_outcome = 'PENDING'",
                workspace);
        jdbc.update("DELETE FROM restore_barrier");
        SilentModeRows.set(fixtureSql, silentBefore);
        reset(slack);
    }

    /** Slack took the answer in the time that the restore lost. */
    @UnboundEntryPoint
    @Test
    void shouldEndAnAnswerWithoutPostingAgainWhenSlackHoldsIt() {
        UUID id = answer(ANSWER);
        ActionTestSupport.raiseBarrier(context);
        historyWithAnswer(ANSWER);

        checks.runDue();
        checks.runDue();

        assertFound(id);
        assertThat(ActionTestSupport.confirmBarrier(context)).isTrue();
        assertThat(barrier.isUp()).isFalse();
        assertNeverPosted(id);
    }

    /** A restore can predate the post and a deletion. Neither the lift nor the end of Silent Mode sends it. */
    @UnboundEntryPoint
    @ParameterizedTest
    @ValueSource(booleans = {false, true})
    void shouldLeaveAnAbsentAnswerUnconfirmedAfterTheLift(boolean silent) {
        UUID id = answer(ANSWER);
        ActionTestSupport.raiseBarrier(context);
        history().thenReturn(new SlackMessageService.Matches(List.of(), false));
        SilentModeRows.set(fixtureSql, silent);

        checks.runDue();
        checks.runDue();

        assertThat(ActionTestSupport.confirmBarrier(context)).isTrue();
        assertThat(barrier.isUp()).isFalse();
        assertUnproven(id, "SLACK_MESSAGE_NOT_FOUND");
        SilentModeRows.turnOff(fixtureSql);
        assertNeverPosted(id);
    }

    /** The restore lost the action. The session had no receipt, so it sends the same call again. */
    @UnboundEntryPoint
    @Test
    void shouldFindTheEarlierAnswerWhenTheSessionSendsItAgainWhileTheBarrierIsUp() {
        ActionTestSupport.raiseBarrier(context);
        UUID id = answer(ANSWER);
        assertThat(action(id)).containsEntry("restore_outcome", "PENDING");
        historyWithAnswer(ANSWER);

        checks.runDue();

        assertFound(id);
        assertNeverPosted(id);
    }

    /**
     * Slack delivers a question again after the lift. A session that kept its store sends the same key. A session that
     * lost the question answers it in new words, under a new key: then nobody can prove that the answer in Slack is
     * this one, and the person still gets no second one.
     */
    @UnboundEntryPoint
    @ParameterizedTest
    @ValueSource(booleans = {true, false})
    void shouldLeaveOneAnswerInSlackWhenTheQuestionIsAnsweredAgainAfterTheLift(boolean sameKey) {
        ActionTestSupport.raiseBarrier(context);
        checks.runDue();
        assertThat(ActionTestSupport.confirmBarrier(context)).isTrue();
        assertThat(barrier.isUp()).isFalse();
        historyWithAnswer(ANSWER);

        UUID id = answer(sameKey ? ANSWER : "answer-2");
        assertThat(action(id)).containsEntry("restore_outcome", "PENDING");
        assertThat(outbox.runNow(id)).isEmpty();
        checks.runDue();

        if (sameKey) assertFound(id);
        else assertUnproven(id, "SLACK_MESSAGE_NOT_FOUND");
        assertNeverPosted(id);
    }

    /** An unreadable history spends no send attempt. */
    @UnboundEntryPoint
    @Test
    void shouldKeepTheAnswerPendingAndTheBarrierUpWhenSlackCannotBeRead() {
        UUID id = answer(ANSWER);
        ActionTestSupport.raiseBarrier(context);
        history().thenThrow(new SlackSendException(workspace, DM, "ratelimited"));

        checks.runDue();
        checks.runDue();

        assertThat(action(id))
                .containsEntry("state", "ADMITTED")
                .containsEntry("restore_outcome", "PENDING")
                .containsEntry("attempts", 0)
                .containsEntry("checks", 1);
        assertThat(barrier.isUp()).isTrue();
        assertThat(receipts).isEmpty();
        assertNeverPosted(id);
    }

    @UnboundEntryPoint
    @Test
    void shouldStopAnUnreadableCheckAfterTheLiftOnlyUnderANewHold() {
        ActionTestSupport.raiseBarrier(context);
        checks.runDue();
        assertThat(ActionTestSupport.confirmBarrier(context)).isTrue();
        var lifted =
                fixtureSql.asCaller(context.getBean(RestoreBarrierReport.class)).read(null, 1);
        assertThat(lifted.state()).isEqualTo(RestoreBarrierReport.State.LIFTED);
        var previous = Objects.requireNonNull(lifted.heldSince());

        UUID id = answer(ANSWER);
        history().thenThrow(new SlackSendException(workspace, DM, "ratelimited"));
        checks.runDue();
        assertThat(action(id))
                .containsEntry("restore_barrier_at", Timestamp.from(previous))
                .containsEntry("restore_outcome", "PENDING")
                .containsEntry("checks", 1);
        assertThat(outbox.runNow(id)).isEmpty();
        assertThat(checks.planStop(previous)).isEmpty();

        var held = checks.hold(previous, lifted.liftedAt(), raised -> {}).orElseThrow();
        assertThat(held.heldSince()).isAfter(previous);
        assertThat(action(id))
                .containsEntry("restore_barrier_at", Timestamp.from(held.heldSince()))
                .containsEntry("restore_outcome", "PENDING")
                .containsEntry("checks", 0);
        checks.runDue();
        verify(slack, times(2)).readOwnMessages(eq(place()), eq(ConnectionPurpose.RESTORE_READBACK), any());
        assertThat(checks.planStop(previous)).isEmpty();
        var plan = checks.planStop(held.heldSince()).orElseThrow();
        assertThat(plan.checks()).contains(id);
        assertThat(checks.stop(plan)).isEqualTo(new RestoreChecks.Stopped(1, 0));

        assertThat(ActionTestSupport.confirmBarrier(context)).isTrue();
        assertThat(barrier.isUp()).isFalse();
        assertUnproven(id, "checks-stopped");
        assertNeverPosted(id);
    }

    private UUID answer(String key) {
        if (key.equals(ANSWER)) {
            notices.reply(
                    workspace,
                    TEAM,
                    "URESTORE",
                    account,
                    new SlackNotice(DM, null, question, "Please link your account.", false));
        } else {
            notices.reply(
                    workspace,
                    TEAM,
                    "URESTORE",
                    new SlackNotice(DM, null, question, "Here is where you can get help.", false),
                    question);
        }
        return Objects.requireNonNull(jdbc.queryForObject(
                "SELECT id FROM agent_action WHERE workspace_id = ? AND idempotency_key = ?",
                UUID.class,
                workspace,
                "slack_notice:" + workspace + ":" + TEAM + ":" + DM + ":" + question
                        + (key.equals(ANSWER) ? "" : ":support")));
    }

    private SlackMessageService.History place() {
        return new SlackMessageService.History(workspace, TEAM, DM, null, question);
    }

    private OngoingStubbing<SlackMessageService.Matches> history() {
        return when(slack.readOwnMessages(eq(place()), eq(ConnectionPurpose.RESTORE_READBACK), any()));
    }

    private void historyWithAnswer(String key) {
        var posted = new Message();
        posted.setMetadata(SlackConversationPosts.noticeMetadata(DeliveryKeys.key(
                Kind.NOTIFY,
                workspace,
                "slack:" + TEAM + ":" + DM + ":" + question + (key.equals(ANSWER) ? "" : ":support"),
                DM)));
        history().thenAnswer(call -> {
            Predicate<Message> match = call.getArgument(2);
            return new SlackMessageService.Matches(match.test(posted) ? List.of(POSTED) : List.of(), false);
        });
    }

    private void assertFound(UUID id) {
        assertThat(action(id))
                .containsEntry("state", "DONE")
                .containsEntry("restore_outcome", "FOUND")
                .containsEntry(
                        "readback_ref", mapper.writeValueAsString(new SlackMessageContent.Receipt(DM, POSTED, null)))
                .containsEntry("attempts", 0);
        assertThat(receipts).containsExactly("confirmed");
    }

    private void assertUnproven(UUID id, String reason) {
        assertThat(action(id))
                .containsEntry("state", "UNCERTAIN")
                .containsEntry("restore_outcome", "UNPROVEN")
                .containsEntry("restore_reason", reason)
                .containsEntry("attempts", 0);
        assertThat(receipts).containsExactly("uncertain");
    }

    private void assertNeverPosted(UUID id) {
        assertThat(outbox.runNow(id)).isEmpty();
        verify(slack, never()).postAdmitted(anyLong(), any(), any());
    }

    private Map<String, @Nullable Object> action(UUID id) {
        return jdbc.queryForMap("""
                SELECT state, restore_barrier_at, restore_outcome, restore_reason, readback_ref, attempts, checks
                FROM agent_action WHERE id = ?
                """, id);
    }
}

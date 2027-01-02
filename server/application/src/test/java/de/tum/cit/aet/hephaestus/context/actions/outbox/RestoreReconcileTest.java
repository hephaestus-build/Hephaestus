package de.tum.cit.aet.hephaestus.context.actions.outbox;

import static de.tum.cit.aet.hephaestus.context.actions.outbox.ActionTestSupport.fixtureOperation;
import static de.tum.cit.aet.hephaestus.context.actions.outbox.ActionTestSupport.fixtureScope;
import static de.tum.cit.aet.hephaestus.context.actions.outbox.ActionTestSupport.undo;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import de.tum.cit.aet.hephaestus.accounts.identities.spi.GitProviderRegistry;
import de.tum.cit.aet.hephaestus.accounts.signin.oauth.OrganizationProject;
import de.tum.cit.aet.hephaestus.context.actions.egress.EgressGuards;
import de.tum.cit.aet.hephaestus.context.actions.egress.OutboundEgressGuard;
import de.tum.cit.aet.hephaestus.context.actions.outbox.ActionTestSupport.StoredKind;
import de.tum.cit.aet.hephaestus.context.actions.spi.FeedbackSendAction;
import de.tum.cit.aet.hephaestus.context.connections.connection.ActiveConnections.MessageTeams;
import de.tum.cit.aet.hephaestus.context.integrations.slack.access.channel.SlackChannelJoinActions;
import de.tum.cit.aet.hephaestus.context.integrations.slack.access.channel.SlackConsentActions;
import de.tum.cit.aet.hephaestus.context.integrations.slack.access.channel.SlackConsentAnnouncement;
import de.tum.cit.aet.hephaestus.context.integrations.slack.actions.conversation.SlackNotice;
import de.tum.cit.aet.hephaestus.context.integrations.slack.actions.conversation.SlackNoticeActions;
import de.tum.cit.aet.hephaestus.context.integrations.slack.connections.messaging.SlackTs;
import de.tum.cit.aet.hephaestus.context.integrations.slack.entities.consent.SlackChannelConsentEvent;
import de.tum.cit.aet.hephaestus.context.integrations.slack.entities.consent.SlackChannelConsentEventRepository;
import de.tum.cit.aet.hephaestus.context.integrations.slack.entities.domain.SlackMonitoredChannel;
import de.tum.cit.aet.hephaestus.mentoring.conversations.settings.MentoringSwitchFixtures;
import de.tum.cit.aet.hephaestus.notifications.delivery.email.EmailAdapter;
import de.tum.cit.aet.hephaestus.organizations.workspaces.contract.Workspaces;
import de.tum.cit.aet.hephaestus.platform.telemetry.metrics.CoreMetrics;
import de.tum.cit.aet.hephaestus.platform.tenancy.OrganizationJobAspect;
import de.tum.cit.aet.hephaestus.platform.tenancy.OrganizationJobs;
import de.tum.cit.aet.hephaestus.testconfig.BaseIntegrationTest;
import de.tum.cit.aet.hephaestus.testconfig.FixtureSql;
import de.tum.cit.aet.hephaestus.testconfig.GaugeFixtures;
import de.tum.cit.aet.hephaestus.testconfig.PostgreSQLTestContainer;
import de.tum.cit.aet.hephaestus.testconfig.UnboundEntryPoint;
import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import java.sql.Timestamp;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.stream.Stream;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.converter.ConvertWith;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.MethodSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.aop.aspectj.annotation.AspectJProxyFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.context.ApplicationContext;
import org.springframework.dao.DataAccessException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.support.TransactionTemplate;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;
import tools.jackson.databind.node.JsonNodeFactory;
import tools.jackson.databind.node.ObjectNode;

/**
 * The restore barrier against PostgreSQL (#5026): while it is up, no action is claimed and nothing is sent; each action
 * that the restore left live is checked or suppressed; the admin can confirm only when none is pending. The barrier is
 * instance-wide, so each test sets aside the live rows that earlier tests left, and lowers the barrier when it ends.
 */
class RestoreReconcileTest extends BaseIntegrationTest {
    private static final Duration LEASE = Duration.ofMinutes(2);
    private static final long WORKSPACE = 997_961L;

    @Autowired
    private ActionStore store;

    @Autowired
    private AgentActionRepository repository;

    @Autowired
    private AgentActions actions;

    @Autowired
    private ActionRevisions revisions;

    @Autowired
    private RestoreBarrier barrier;

    @Autowired
    private RestoreCheckStore checks;

    @Autowired
    private ObjectMapper mapper;

    @Autowired
    @FixtureSql.Rows
    private JdbcTemplate jdbc;

    @Autowired
    private ApplicationContext context;

    @Autowired
    private TransactionTemplate transactions;

    /** One scripted adapter per kind under test: a check returns what its payload's {@code n} names. */
    private final Map<String, CheckResult> script = new ConcurrentHashMap<>();

    private final List<ActionEnded> ends = new CopyOnWriteArrayList<>();
    private final List<UUID> executed = new CopyOnWriteArrayList<>();
    private final List<String> seenDeliveryKeys = new CopyOnWriteArrayList<>();

    /** The target of a check that has follow-up data. */
    private record ReadTarget(String target) implements RestoreFollowUp.Data {}

    private enum StoredChoice {
        KNOWN
    }

    private final class Scripted implements ActionAdapter, RestoreFollowUp {
        private final ActionKind kind;

        Scripted(ActionKind kind) {
            this.kind = kind;
        }

        @Override
        public ActionKind kind() {
            return kind;
        }

        @Override
        public void holdOwner(ActionRef action) {}

        @Override
        public boolean sourceIsCurrent(@Nullable Long workspaceId, JsonNode payload, boolean writeStarted) {
            return true;
        }

        @Override
        public @Nullable ActionStopReason switchedOff(
                @Nullable Long workspaceId, JsonNode payload, boolean writeStarted) {
            return null;
        }

        @Override
        public InactiveWorkspace whileInactive(String idempotencyKey, JsonNode payload) {
            return InactiveWorkspace.ADAPTER_DECIDES;
        }

        @Override
        public ActionResult execute(ActionAttempt attempt) {
            if (!attempt.fence().beginWrite()) return new ActionResult.Abandoned();
            if (!guard().deliveryAllowed("slack-notice")) return new ActionResult.Cancelled(ActionStopReason.SILENCED);
            executed.add(attempt.id());
            seenDeliveryKeys.add(attempt.deliveryKey());
            return new ActionResult.Done(null);
        }

        @Override
        public CheckResult check(ActionCheck check) {
            seenDeliveryKeys.add(check.deliveryKey());
            if (check.payload().has("choice"))
                ActionCheck.decode(() -> mapper.treeToValue(check.payload().get("choice"), StoredChoice.class));
            CheckResult result = script.get(check.payload().path("n").asString());
            if (result == null) throw new IllegalStateException("provider unreadable");
            return result;
        }

        @Override
        public void apply(ActionCheck check, RestoreFollowUp.Data data) {
            var read = (ReadTarget) data;
            checks.recordTargetRead(
                    Objects.requireNonNull(check.workspaceId()), read.target(), check.barrierHeldSince());
        }

        @Override
        public void ended(ActionEnded ended) {
            ends.add(ended);
        }
    }

    private List<ActionAdapter> adapters() {
        var scripted = List.<ActionAdapter>of(
                new Scripted(EmailAdapter.KIND),
                new Scripted(ActionTestSupport.WORK_COMMENT),
                new Scripted(SlackMessageAdapter.NOTICE));
        return Stream.concat(
                        context.getBeansOfType(ActionAdapter.class).values().stream()
                                .filter(adapter -> scripted.stream()
                                        .noneMatch(s -> s.kind().equals(adapter.kind()))),
                        scripted.stream())
                .toList();
    }

    private RestoreChecks restoreChecks() {
        return scheduled(adapters());
    }

    /** With its schedule's advice, and with the beans that bind no caller. */
    private RestoreChecks scheduled(List<ActionAdapter> adapters) {
        var proxy = new AspectJProxyFactory(new RestoreChecks(
                context.getBean(OrganizationJobs.class),
                context.getBean(RestoreCheckStore.class),
                mapper,
                adapters,
                new SimpleMeterRegistry()));
        proxy.setProxyTargetClass(true);
        proxy.addAspect(context.getBean(OrganizationJobAspect.class));
        return proxy.getProxy();
    }

    private ActionExecutor executor() {
        return new ActionExecutor(
                context.getBean(ActionStore.class),
                mapper,
                context.getBean(Workspaces.class),
                adapters(),
                new SimpleMeterRegistry());
    }

    @BeforeEach
    void callTheServicesInTheOrganization() {
        store = fixtureSql.asCaller(store);
        repository = fixtureSql.asCaller(repository);
        actions = fixtureSql.asCaller(actions);
        barrier = fixtureSql.asCaller(barrier);
        checks = fixtureSql.asCaller(checks);
        transactions = fixtureSql.asCaller(transactions);
    }

    /** Raises the barrier as a restore does, and sets aside the live rows that earlier tests left. */
    private void raise(List<UUID> ours) {
        // A live lease from another test would also keep this hold up.
        jdbc.update(
                "UPDATE agent_action SET leased_until = now() - interval '1 second' "
                        + "WHERE state = 'EXECUTING' AND NOT (CAST(id AS text) = ANY (string_to_array(?, ',')))",
                String.join(",", ours.stream().map(UUID::toString).toList()));
        barrier.raise();
        jdbc.update(
                "UPDATE agent_action SET restore_outcome = 'REPEATS', check_after = NULL"
                        + " WHERE restore_outcome = 'PENDING' AND NOT (CAST(id AS text) = ANY (string_to_array(?, ',')))",
                String.join(",", ours.stream().map(UUID::toString).toList()));
    }

    @AfterEach
    void lowerTheBarrier() {
        jdbc.update(
                "UPDATE agent_action SET restore_outcome = NULL, restore_barrier_at = NULL, check_after = NULL,"
                        + " check_leased_until = NULL, check_token = NULL WHERE ended_at IS NULL AND restore_outcome IS NOT NULL");
        jdbc.update("DELETE FROM restore_barrier");
    }

    @Test
    void shouldBlockACommentFromBeforeTheReleaseEvenAfterWorkResumes() {
        var before = Instant.EPOCH;
        assertThat(barrier.allowsSendFor(before)).isTrue();
        var held = barrier.raise().heldSince();
        assertThat(barrier.allowsSendFor(held.plusSeconds(60))).isFalse();
        jdbc.update("UPDATE restore_barrier SET lifted_at=?, lift_counts='{}' WHERE id=1", Timestamp.from(held));
        assertThat(barrier.allowsSendFor(before)).isFalse();
        assertThat(barrier.allowsSendFor(held)).isFalse();
        assertThat(barrier.allowsSendFor(held.plusNanos(1000))).isTrue();
    }

    @UnboundEntryPoint
    @Test
    void shouldHoldEveryClaimAndCheckEachPendingActionWhileTheBarrierIsUp() {
        UUID found = enqueue(SlackMessageAdapter.NOTICE, "lane:" + UUID.randomUUID(), "found");
        UUID absent = enqueue(SlackMessageAdapter.NOTICE, "lane:" + UUID.randomUUID(), "absent");
        script.put("found", new CheckResult.Found("message-1"));
        script.put("absent", new CheckResult.Absent());
        raise(List.of(found, absent));

        assertThat(store.claim(16, LEASE)).isEmpty();
        assertThat(store.claim(found, LEASE)).isEmpty();
        assertThatThrownBy(
                        () -> store.start(request(SlackMessageAdapter.NOTICE, "lane:" + UUID.randomUUID(), "x"), LEASE))
                .isInstanceOf(SendingHeldException.class);
        assertThat(barrier.isUp()).isTrue();

        restoreChecks().runDue();

        assertThat(row(found)).containsEntry("state", "DONE").containsEntry("restore_outcome", "FOUND");
        assertThat(row(found)).containsEntry("readback_ref", "message-1");
        assertThat(ends).anyMatch(ended -> ended.id().equals(found) && ended.state() == ActionState.DONE);
        assertThat(row(absent)).containsEntry("state", "ADMITTED").containsEntry("restore_outcome", "ABSENT");
        assertThat(executed).isEmpty();

        restoreChecks().runDue();

        assertThat(barrier.isUp()).as("the scheduler cannot release a hold").isTrue();
        transactions.executeWithoutResult(
                _ -> assertThat(barrier.heldForStart()).isTrue());
        assertThat(ActionTestSupport.confirmBarrier(context)).isTrue();
        assertThat(barrier.isUp()).isFalse();
        transactions.executeWithoutResult(
                _ -> assertThat(barrier.heldForStart()).isFalse());
        jdbc.update("UPDATE agent_action SET next_attempt_at = now() WHERE id = ?", absent);
        runNow(absent);
        assertThat(executed).containsExactly(absent);
    }

    @UnboundEntryPoint
    @Test
    void shouldGiveTheStoredDeliveryKeyToBothTheCheckAndTheAttempt() {
        String identity = UUID.randomUUID().toString();
        String key = "task:v1:" + identity;
        UUID action = actions.enqueue(new ActionRequest(
                SlackMessageAdapter.NOTICE,
                workspace(),
                "lane:" + identity,
                "restore:" + identity + ":KNOWN",
                key,
                payload("absent"),
                null,
                3,
                null,
                null,
                fixtureScope(SlackMessageAdapter.NOTICE)));
        script.put("absent", new CheckResult.Absent());
        raise(List.of(action));

        restoreChecks().runDue();
        assertThat(seenDeliveryKeys).containsExactly(key);

        restoreChecks().runDue();
        assertThat(ActionTestSupport.confirmBarrier(context)).isTrue();
        jdbc.update("UPDATE agent_action SET next_attempt_at = now() WHERE id = ?", action);
        runNow(action);
        assertThat(executed).containsExactly(action);
        assertThat(seenDeliveryKeys).containsExactly(key, key);
    }

    @UnboundEntryPoint
    @Test
    void shouldCheckTwoPendingActionsOfOneLaneAtOnce() {
        String lane = "lane:" + UUID.randomUUID();
        UUID first = enqueue(SlackMessageAdapter.NOTICE, lane, "absent");
        UUID second = enqueue(SlackMessageAdapter.NOTICE, lane, "found");
        script.put("found", new CheckResult.Found(null));
        script.put("absent", new CheckResult.Absent());
        raise(List.of(first, second));

        restoreChecks().runDue();

        assertThat(row(first)).containsEntry("restore_outcome", "ABSENT");
        assertThat(row(second)).containsEntry("restore_outcome", "FOUND").containsEntry("state", "DONE");
    }

    @UnboundEntryPoint
    @Test
    void shouldKeepAnUnreadableCheckPendingWithoutSpendingAnAttempt() {
        UUID id = enqueue(SlackMessageAdapter.NOTICE, "lane:" + UUID.randomUUID(), "unreadable");
        raise(List.of(id));

        restoreChecks().runDue();
        restoreChecks().runDue();

        assertThat(row(id))
                .containsEntry("state", "ADMITTED")
                .containsEntry("restore_outcome", "PENDING")
                .containsEntry("attempts", 0)
                .containsEntry("checks", 1);
        assertThat(jdbc.queryForObject(
                        "SELECT check_after > now() + interval '50 seconds' FROM agent_action WHERE id = ?",
                        Boolean.class,
                        id))
                .isTrue();
        assertThat(barrier.isUp()).isTrue();
    }

    @Test
    void shouldLeaveAPendingActionToItsCheckWhenItExpiresOrItsOwnerWithdrawsIt() {
        String lane = "lane:" + UUID.randomUUID();
        UUID id = enqueueIn(workspace(), FeedbackSendAction.POST, lane, "unreadable");
        jdbc.update("UPDATE agent_action SET expires_at = now() - interval '1 second' WHERE id = ?", id);
        raise(List.of(id));

        assertThat(store.findStale(1000)).doesNotContain(id);
        assertThat(store.endStale(id, ended -> {})).isEmpty();
        Withdrawal withdrawal = transactions.execute(status -> actions.withdraw(WORKSPACE, lane));
        assertThat(withdrawal).isEqualTo(Withdrawal.MAY_HAVE_BEEN_SENT);
        String key = Objects.requireNonNull(
                jdbc.queryForObject("SELECT idempotency_key FROM agent_action WHERE id = ?", String.class, id));
        Optional<LaneAction> newest = transactions.execute(status -> actions.newestWithKeyPrefix(WORKSPACE, key));
        assertThat(newest)
                .hasValueSatisfying(action -> assertThat(action.state()).isEqualTo(ActionState.EXECUTING));
        assertThat(row(id)).containsEntry("state", "ADMITTED").containsEntry("restore_outcome", "PENDING");
    }

    /** The check can have found a part of the effect, and the effect that repeats was not looked for. */
    @UnboundEntryPoint
    @Test
    void shouldNotSayNotSentForAnActionThatTheBarrierMarked() {
        String checked = "lane:" + UUID.randomUUID();
        String repeated = "lane:" + UUID.randomUUID();
        UUID absent = enqueueIn(workspace(), FeedbackSendAction.POST, checked, "absent");
        UUID removal = enqueueIn(workspace(), FeedbackSendAction.RETRACT, repeated, "removal");
        script.put("absent", new CheckResult.Absent());
        raise(List.of(absent, removal));
        restoreChecks().runDue();
        assertThat(row(absent)).containsEntry("restore_outcome", "ABSENT");
        assertThat(row(removal)).containsEntry("restore_outcome", "REPEATS");

        for (String lane : List.of(checked, repeated)) {
            Withdrawal withdrawal = transactions.execute(status -> actions.withdraw(WORKSPACE, lane));
            assertThat(withdrawal).isEqualTo(Withdrawal.MAY_HAVE_BEEN_SENT);
        }

        assertThat(row(absent)).containsEntry("state", "CANCELLED");
        assertThat(row(removal)).containsEntry("state", "CANCELLED");
    }

    /** A withdrawn action needs no check, but its live attempt must end before confirmation. */
    @Test
    void shouldNotCheckAnActionThatItsOwnerWithdrewBeforeTheBarrier() {
        String lane = "lane:" + UUID.randomUUID();
        UUID id = enqueueIn(workspace(), FeedbackSendAction.POST, lane, "unreadable");
        claimNow(id);
        Withdrawal withdrawal = transactions.execute(status -> actions.withdraw(WORKSPACE, lane));
        assertThat(withdrawal).isEqualTo(Withdrawal.WILL_STOP);

        raise(List.of(id));

        assertThat(row(id)).containsEntry("restore_outcome", null);
        assertThat(ActionTestSupport.confirmBarrier(context)).isFalse();
        jdbc.update("UPDATE agent_action SET leased_until = now() - interval '1 second' WHERE id = ?", id);
        assertThat(ActionTestSupport.confirmBarrier(context)).isTrue();
        assertThat(store.findStale(1000)).contains(id);
        store.endStale(id, ended -> {});
        assertThat(row(id)).containsEntry("state", "CANCELLED").containsEntry("stop_reason", "WITHDRAWN");
    }

    @UnboundEntryPoint
    @Test
    void shouldSuppressAnEmailThatWasLiveAtTheRestore() {
        UUID id = enqueue(EmailAdapter.KIND, "lane:" + UUID.randomUUID(), "email");
        raise(List.of(id));

        restoreChecks().runDue();

        assertThat(row(id))
                .containsEntry("state", "UNCERTAIN")
                .containsEntry("stop_reason", "RESTORE_UNPROVEN")
                .containsEntry("restore_outcome", "SUPPRESSED");
        assertThat(ends)
                .anyMatch(ended -> ended.id().equals(id) && ended.reason() == ActionStopReason.RESTORE_UNPROVEN);
    }

    @UnboundEntryPoint
    @Test
    void shouldSendAnEmailThatWasCreatedWhileTheBarrierWasUpAfterTheLift() {
        raise(List.of());
        UUID id = enqueue(EmailAdapter.KIND, "lane:" + UUID.randomUUID(), "email");

        restoreChecks().runDue();

        assertThat(row(id)).containsEntry("state", "ADMITTED").containsEntry("restore_outcome", null);
        assertThat(ActionTestSupport.confirmBarrier(context)).isTrue();
        assertThat(barrier.isUp()).isFalse();
        jdbc.update("UPDATE agent_action SET next_attempt_at = now() WHERE id = ?", id);
        runNow(id);
        assertThat(executed).contains(id);
    }

    @Test
    void shouldCheckAnActionOfACheckedKindThatWasAdmittedWhileTheBarrierWasUp() {
        raise(List.of());
        Instant heldSince = databaseTime("SELECT held_since FROM restore_barrier WHERE id = 1");
        UUID id = enqueueScoped(workspace(), new RestoreScope.SourceTime(heldSince.plusSeconds(1)), "found");

        assertThat(row(id)).containsEntry("restore_outcome", "PENDING");
    }

    /** An action that its caller enqueued while the lift ran commits pending after it, and is still checked. */
    @UnboundEntryPoint
    @Test
    void shouldCheckAnActionThatCommitsPendingAfterTheLift() {
        UUID id = enqueue(SlackMessageAdapter.NOTICE, "lane:" + UUID.randomUUID(), "found");
        raise(List.of());
        restoreChecks().runDue();
        assertThat(ActionTestSupport.confirmBarrier(context)).isTrue();
        assertThat(barrier.isUp()).isFalse();
        jdbc.update(
                "UPDATE agent_action SET restore_outcome = 'PENDING', check_after = now(),"
                        + " restore_barrier_at = (SELECT held_since FROM restore_barrier) WHERE id = ?",
                id);
        script.put("found", new CheckResult.Found(null));

        assertThat(store.claim(id, LEASE)).isEmpty();
        restoreChecks().runDue();

        assertThat(row(id)).containsEntry("state", "DONE").containsEntry("restore_outcome", "FOUND");
    }

    @UnboundEntryPoint
    @Test
    void shouldCheckAnEarlierSourceAfterTheLiftWithoutChangingTheLift() {
        Instant heldSince = raiseAndLift();
        var lift = jdbc.queryForMap("SELECT lifted_at, lift_counts FROM restore_barrier WHERE id = 1");

        UUID id = enqueueScoped(workspace(), new RestoreScope.SourceTime(heldSince.minusSeconds(1)), "found");

        assertThat(row(id)).containsEntry("restore_outcome", "PENDING");
        assertThat(store.claim(id, LEASE)).isEmpty();
        script.put("found", new CheckResult.Found("already-posted"));
        restoreChecks().runDue();
        assertThat(row(id)).containsEntry("state", "DONE").containsEntry("readback_ref", "already-posted");
        assertThat(jdbc.queryForMap("SELECT lifted_at, lift_counts FROM restore_barrier WHERE id = 1"))
                .isEqualTo(lift);
    }

    @Test
    void shouldSkipTheCheckWhenTheSourceIsAfterTheBarrier() {
        Instant heldSince = raiseAndLift();

        UUID id = enqueueScoped(workspace(), new RestoreScope.SourceTime(heldSince.plusSeconds(1)), "found");

        assertThat(row(id)).containsEntry("restore_outcome", null);
    }

    @ParameterizedTest
    @CsvSource({
        "SLACK_NOTICE, SOURCE_TIME, false,",
        "SLACK_CONSENT, SOURCE_TIME, false,",
        "WORK_COMMENT, TARGET, false, POST",
        "WORK_COMMENT, NOT_NEEDED, false, RETRACT",
        "SLACK_JOIN, NOT_NEEDED, false,",
        "EMAIL, NOT_NEEDED, false,",
        "INTEGRATION, SOURCE_TIME, false,"
    })
    void shouldApplyTheDeclaredScopeToAdmissions(
            @ConvertWith(StoredKind.class) ActionKind kind,
            RestoreScopeRule rule,
            boolean delayed,
            @Nullable FeedbackSendAction operation) {
        Instant earlier = raiseAndLift().minusSeconds(1);
        RestoreScope scope = switch (rule) {
            case SOURCE_TIME -> new RestoreScope.SourceTime(earlier);
            case TARGET -> new RestoreScope.Target("work:" + UUID.randomUUID(), earlier);
            case NOT_NEEDED -> RestoreScope.NotNeeded.INSTANCE;
        };
        ActionRequest request =
                scopedRequest(kind, operation, kind.instanceLevel() ? null : workspace(), scope, "found", null);

        UUID id = actions.enqueue(request);
        if (delayed) {
            jdbc.update("UPDATE agent_action SET next_attempt_at = now() + interval '1 hour' WHERE id = ?", id);
        }

        assertThat(row(id)).containsEntry("restore_outcome", rule == RestoreScopeRule.NOT_NEEDED ? null : "PENDING");
    }

    @Test
    void shouldCheckASlackNoticeUsingTheMessageTime() {
        Instant heldSince = raiseAndLift();
        long workspaceId = workspace();
        var providers = mock(GitProviderRegistry.class);
        when(providers.resolveServerId(anyString(), anyString())).thenReturn(1L);
        var notices = new SlackNoticeActions(
                actions,
                revisions,
                mapper,
                providers,
                mock(MessageTeams.class),
                List.of(MentoringSwitchFixtures.allOn()));
        String channel = "D" + UUID.randomUUID();
        String ts = SlackTs.ofInstant(heldSince.minusSeconds(1));

        notices.reply(workspaceId, "T1", "U1", null, new SlackNotice(channel, null, ts, "Notice", false));

        assertPending("slack_notice:" + workspaceId + ":T1:" + channel + ":" + ts);
    }

    /** A new revision of an ended action goes past no barrier: it waits for the check that a new action waits for. */
    @Test
    void shouldCheckANewRevisionThatStartsWhileTheBarrierIsUp() {
        var request = scopedRequest(
                SlackMessageAdapter.NOTICE, workspace(), new RestoreScope.SourceTime(Instant.EPOCH), "absent", null);
        UUID id = actions.enqueue(request);
        var claim = store.claim(id, LEASE).orElseThrow();
        store.settle(claim, new ActionResult.Failed(ActionStopReason.REJECTED), ended -> {});
        assertThat(row(id)).containsEntry("restore_outcome", null);
        raise(List.of());

        assertThat(revisions.enqueueAgain(request, Duration.ZERO, Set.of(ActionState.FAILED)))
                .contains(id);

        assertThat(row(id)).containsEntry("state", "ADMITTED").containsEntry("restore_outcome", "PENDING");
        assertThat(store.claim(id, LEASE)).isEmpty();
        assertThat(ActionTestSupport.confirmBarrier(context))
                .as("the barrier waits for the check")
                .isFalse();
        script.put("absent", new CheckResult.Absent());
        restoreChecks().run(claimCheck(id));
        assertThat(ActionTestSupport.confirmBarrier(context)).isTrue();
        assertThat(store.claim(id, LEASE)).isPresent();
    }

    @Test
    void shouldCheckAConsentRetryFromBeforeTheBarrierAndSkipTheChannelJoin() {
        Instant heldSince = raiseAndLift();
        long workspaceId = workspace();
        UUID marker = UUID.randomUUID();
        long requestId = marker.getLeastSignificantBits() >>> 1;
        var events = mock(SlackChannelConsentEventRepository.class);
        when(events.findFirstActivationTime(workspaceId, "C1", 0L)).thenReturn(heldSince.minusSeconds(1));
        var channel = mock(SlackMonitoredChannel.class);
        when(channel.getWorkspaceId()).thenReturn(workspaceId);
        when(channel.getId()).thenReturn(1L);
        when(channel.getSlackChannelId()).thenReturn("C1");
        when(channel.getSlackTeamId()).thenReturn("T1");
        when(channel.getConsentAnnouncementId()).thenReturn(marker);
        var retry = mock(SlackChannelConsentEvent.class);
        when(retry.getId()).thenReturn(requestId);
        var consent = new SlackConsentActions(actions, events, mapper);
        var joins = new SlackChannelJoinActions(actions, events, mapper);

        consent.enqueue(channel, retry, true);
        joins.enqueue(channel, requestId);

        assertPending(SlackConsentAnnouncement.idempotencyKey(workspaceId, requestId));
        UUID join = kept("slack_join:" + workspaceId + ":1:" + requestId).getFirst();
        assertThat(row(join)).containsEntry("restore_outcome", null);
    }

    @Test
    void shouldStartAnActionThatNeedsNoCheckAfterTheLift() {
        raiseAndLift();
        var claim = store.start(
                        scopedRequest(EmailAdapter.KIND, null, RestoreScope.NotNeeded.INSTANCE, "email", null), LEASE)
                .orElseThrow();

        assertThat(row(claim.id())).containsEntry("state", "EXECUTING").containsEntry("restore_outcome", null);
    }

    @Test
    void shouldRefuseASynchronousStartWhenTheSourceNeedsACheck() {
        Instant earlier = raiseAndLift().minusSeconds(1);
        var request = scopedRequest(
                SlackMessageAdapter.NOTICE, workspace(), new RestoreScope.SourceTime(earlier), "found", null);

        assertThatThrownBy(() -> store.start(request, LEASE)).isInstanceOf(SendingHeldException.class);
        assertThat(kept(request.idempotencyKey())).isEmpty();
    }

    @Test
    void shouldSkipTheCheckWhenTheTargetWasCreatedAfterTheBarrier() {
        Instant heldSince = raiseAndLift();
        UUID id = enqueueScoped(
                workspace(), new RestoreScope.Target("work:" + UUID.randomUUID(), heldSince.plusSeconds(1)), "found");

        assertThat(row(id)).containsEntry("restore_outcome", null);
    }

    @Test
    void shouldRecordRestoreHeldWhenTheDeadlinePassesDuringTheCheck() {
        Instant heldSince = raiseAndLift();
        var request = scopedRequest(
                ActionTestSupport.WORK_COMMENT,
                workspace(),
                new RestoreScope.Target("work:" + UUID.randomUUID(), heldSince.minusSeconds(1)),
                "target",
                null);
        UUID id = actions.enqueue(request);
        var claim = claimCheck(id);
        jdbc.update("UPDATE agent_action SET expires_at = now() - interval '1 second' WHERE id = ?", id);
        script.put("target", new CheckResult.Absent());

        restoreChecks().run(claim);
        store.endStale(id, ends::add);

        assertThat(row(id)).containsEntry("state", "CANCELLED").containsEntry("stop_reason", "RESTORE_HELD");
    }

    @Test
    void shouldRecordNoTargetReadWhenACheckReturnsUnknown() {
        Instant heldSince = raiseAndLift();
        long workspaceId = workspace();
        String target = "work:" + UUID.randomUUID();
        UUID id = enqueueScoped(workspaceId, new RestoreScope.Target(target, heldSince.minusSeconds(1)), "target");
        script.put("target", new CheckResult.Unknown());

        restoreChecks().run(claimCheck(id));

        assertThat(row(id)).containsEntry("restore_outcome", "PENDING");
        assertThat(targetRead(workspaceId, target, heldSince)).isFalse();
    }

    @Test
    void shouldSkipTheCheckWhenNoBarrierHasBeenRaised() {
        UUID source = enqueueScoped(workspace(), new RestoreScope.SourceTime(Instant.EPOCH), "found");
        UUID target = enqueueScoped(
                workspace(), new RestoreScope.Target("work:" + UUID.randomUUID(), Instant.EPOCH), "found");

        assertThat(row(source)).containsEntry("restore_outcome", null);
        assertThat(row(target)).containsEntry("restore_outcome", null);
    }

    @Test
    void shouldCheckATargetWithoutARecordedRead() {
        raiseAndLift();

        UUID id = enqueueScoped(
                workspace(), new RestoreScope.Target("work:" + UUID.randomUUID(), Instant.EPOCH), "found");

        assertThat(row(id)).containsEntry("restore_outcome", "PENDING");
    }

    @Test
    void shouldSkipTheCheckWhenTheWorkspaceReadTheTargetForThisBarrier() {
        Instant heldSince = raiseAndLift();
        long workspaceId = workspace();
        String target = "work:" + UUID.randomUUID();
        transactions.executeWithoutResult(status -> checks.recordTargetRead(workspaceId, target, heldSince));

        UUID id = enqueueScoped(workspaceId, new RestoreScope.Target(target, Instant.EPOCH), "found");

        assertThat(row(id)).containsEntry("restore_outcome", null);
    }

    @Test
    void shouldCheckATargetWhenItsReadBelongsToAnOlderBarrier() {
        Instant earlier = raiseAndLift();
        long workspaceId = workspace();
        String target = "work:" + UUID.randomUUID();
        transactions.executeWithoutResult(status -> checks.recordTargetRead(workspaceId, target, earlier));
        raiseAndLift();

        UUID id = enqueueScoped(workspaceId, new RestoreScope.Target(target, Instant.EPOCH), "found");

        assertThat(row(id)).containsEntry("restore_outcome", "PENDING");
    }

    @Test
    void shouldCheckATargetWhenItsReadBelongsToAnotherWorkspace() {
        Instant heldSince = raiseAndLift();
        String target = "work:" + UUID.randomUUID();
        long otherWorkspace = workspace(WORKSPACE + 1);
        transactions.executeWithoutResult(status -> checks.recordTargetRead(otherWorkspace, target, heldSince));

        UUID id = enqueueScoped(workspace(), new RestoreScope.Target(target, Instant.EPOCH), "found");

        assertThat(row(id)).containsEntry("restore_outcome", "PENDING");
    }

    @Test
    void shouldApplyFollowUpOnlyForTheCurrentCheckToken() {
        Instant heldSince = raiseAndLift();
        long workspaceId = workspace();
        String target = "work:" + UUID.randomUUID();
        var scope = new RestoreScope.Target(target, Instant.EPOCH);
        UUID id = enqueueScoped(workspaceId, scope, "target");
        script.put("target", new CheckResult.WithFollowUp(new CheckResult.Absent(), new ReadTarget(target)));
        var stale = claimCheck(id);
        jdbc.update("UPDATE agent_action SET check_leased_until = now() - interval '1 second' WHERE id = ?", id);
        var current = claimCheck(id);
        assertThat(current.token()).isNotEqualTo(stale.token());

        var runner = restoreChecks();
        runner.run(stale);

        assertThat(row(id)).containsEntry("restore_outcome", "PENDING");
        assertThat(targetRead(workspaceId, target, heldSince)).isFalse();

        runner.run(current);

        assertThat(row(id)).containsEntry("restore_outcome", "ABSENT");
        assertThat(targetRead(workspaceId, target, heldSince)).isTrue();
    }

    /** The stop takes the check's outcome first, so a check that settles after it records nothing. */
    @Test
    void shouldRecordNothingForACheckThatSettlesAfterAnInstanceAdminStoppedIt() {
        long workspaceId = workspace();
        String target = "work:" + UUID.randomUUID();
        UUID id = enqueueScoped(workspaceId, new RestoreScope.Target(target, Instant.EPOCH), "late");
        script.put("late", new CheckResult.WithFollowUp(new CheckResult.Found("message-1"), new ReadTarget(target)));
        raise(List.of(id));
        Instant heldSince = databaseTime("SELECT held_since FROM restore_barrier WHERE id = 1");
        var claim = claimCheck(id);
        var runner = restoreChecks();

        assertThat(runner.stop(runner.planStop(heldSince).orElseThrow())).isEqualTo(new RestoreChecks.Stopped(1, 0));
        runner.run(claim);

        assertThat(row(id))
                .containsEntry("state", "UNCERTAIN")
                .containsEntry("restore_outcome", "UNPROVEN")
                .containsEntry("restore_reason", RestoreChecks.STOPPED)
                .containsEntry("readback_ref", null);
        assertThat(targetRead(workspaceId, target, heldSince)).isFalse();
        assertThat(ends)
                .filteredOn(ended -> ended.id().equals(id))
                .singleElement()
                .extracting(ActionEnded::state)
                .isEqualTo(ActionState.UNCERTAIN);
    }

    /** The hold covers the installation, so an organization that is suspended or awaits erasure must end its checks too. */
    @UnboundEntryPoint
    @ParameterizedTest
    @ValueSource(strings = {"SUSPENDED", "ERASING"})
    void shouldFinishTheChecksOfAnOrganizationThatIsNotActive(String state) {
        var owner = PostgreSQLTestContainer.ownerJdbc();
        try {
            long second = Objects.requireNonNull(owner.queryForObject(
                    "INSERT INTO organization(host,name) VALUES ('held.example.test','Held') RETURNING id",
                    Long.class));
            long elsewhere = OrganizationProject.create(owner, second).workspace();
            raise(List.of());
            UUID checked = heldIn(owner, second, elsewhere, SlackMessageAdapter.NOTICE);
            UUID suppressed = heldIn(owner, second, null, EmailAdapter.KIND);
            owner.update(
                    "UPDATE organization SET state=?, erase_after=CASE WHEN ?='ERASING' THEN now()+interval '1 day' END"
                            + " WHERE id=?",
                    state,
                    state,
                    second);
            script.put("elsewhere", new CheckResult.Found("message-1"));
            var meters = new SimpleMeterRegistry();
            var gauges = GaugeFixtures.stored(meters, fixtureSql.first());
            new ActionBacklogSampler(
                    repository,
                    new ActionUncertainty(repository),
                    context.getBean(ActionKinds.class),
                    meters,
                    gauges,
                    context.getBean(OrganizationJobs.class));
            gauges.sample();
            assertThat(meters.get(CoreMetrics.RESTORE_CHECK_OLDEST_PENDING_SECONDS)
                            .gauge()
                            .value())
                    .as("the alert sees the checks of an organization that is not active")
                    .isGreaterThanOrEqualTo(3600);
            assertThat(ActionTestSupport.confirmBarrier(context)).isFalse();

            restoreChecks().runDue();

            assertThat(owner.queryForList(
                            "SELECT restore_outcome FROM agent_action WHERE id IN (?,?) ORDER BY restore_outcome",
                            String.class,
                            checked,
                            suppressed))
                    .containsExactly("FOUND", "SUPPRESSED");
            assertThat(ActionTestSupport.confirmBarrier(context)).isTrue();
        } finally {
            databaseTestUtils.cleanDatabase();
        }
    }

    private static UUID heldIn(JdbcTemplate owner, long organization, @Nullable Long workspace, ActionKind kind) {
        UUID id = UUID.randomUUID();
        owner.update("""
                INSERT INTO agent_action (id, organization_id, workspace_id, kind, lane_key, idempotency_key,
                    delivery_key, state, payload, max_attempts, next_attempt_at, created_at, updated_at,
                    restore_barrier_at, restore_outcome, check_after, wanted, seen)
                SELECT ?, ?, ?, ?, ?, ?, ?, 'ADMITTED', '{"n":"elsewhere"}'::jsonb, 3, now(), now() - interval '1 hour',
                       now(), held_since - interval '1 hour', 'PENDING', now(), 'PRESENT', 'NOTHING'
                  FROM restore_barrier WHERE id = 1
                """, id, organization, workspace, kind.name(), "lane:" + id, "key:" + id, "delivery:" + id);
        return id;
    }

    /** A purge can remove the workspace while the provider answers. */
    @Test
    void shouldWriteNothingBackForAWorkspaceThatWasPurgedDuringTheProviderRead() {
        long purged = workspace(WORKSPACE + 2);
        String target = "work:" + UUID.randomUUID();
        UUID id = enqueueScoped(purged, new RestoreScope.Target(target, Instant.EPOCH), "purged");
        script.put("purged", new CheckResult.WithFollowUp(new CheckResult.Absent(), new ReadTarget(target)));
        raise(List.of(id));
        Instant heldSince = databaseTime("SELECT held_since FROM restore_barrier WHERE id = 1");
        var claim = claimCheck(id);
        jdbc.update("DELETE FROM agent_action WHERE workspace_id = ?", purged);

        restoreChecks().run(claim);

        assertThat(targetRead(purged, target, heldSince)).isFalse();
        assertThat(ends).noneMatch(ended -> ended.id().equals(id));
    }

    /** A check that returns data its adapter cannot record ends unproven, rather than failing on every check. */
    @Test
    void shouldEndACheckUnprovenWhenItsAdapterCannotRecordTheData() {
        Instant heldSince = raiseAndLift();
        UUID id = enqueueScoped(workspace(), new RestoreScope.SourceTime(heldSince.minusSeconds(1)), "follow-up");
        script.put("follow-up", new CheckResult.WithFollowUp(new CheckResult.Absent(), new ReadTarget("work:1")));
        var scripted = new Scripted(SlackMessageAdapter.NOTICE);
        ActionAdapter recordsNothing = new ActionAdapter() {
            @Override
            public ActionKind kind() {
                return scripted.kind();
            }

            @Override
            public void holdOwner(ActionRef action) {}

            @Override
            public boolean sourceIsCurrent(@Nullable Long workspaceId, JsonNode payload, boolean writeStarted) {
                return true;
            }

            @Override
            public @Nullable ActionStopReason switchedOff(
                    @Nullable Long workspaceId, JsonNode payload, boolean writeStarted) {
                return null;
            }

            @Override
            public InactiveWorkspace whileInactive(String idempotencyKey, JsonNode payload) {
                return scripted.whileInactive(idempotencyKey, payload);
            }

            @Override
            public ActionResult execute(ActionAttempt attempt) {
                return scripted.execute(attempt);
            }

            @Override
            public CheckResult check(ActionCheck check) {
                return scripted.check(check);
            }

            @Override
            public void ended(ActionEnded ended) {
                scripted.ended(ended);
            }
        };
        var adapters = Stream.concat(
                        adapters().stream().filter(adapter -> !adapter.kind().equals(SlackMessageAdapter.NOTICE)),
                        Stream.of(recordsNothing))
                .toList();

        new RestoreChecks(context.getBean(OrganizationJobs.class), checks, mapper, adapters, new SimpleMeterRegistry())
                .run(claimCheck(id));

        assertThat(row(id))
                .containsEntry("state", "UNCERTAIN")
                .containsEntry("restore_outcome", "UNPROVEN")
                .containsEntry("restore_reason", RestoreChecks.FOLLOW_UP_UNSUPPORTED);
    }

    @UnboundEntryPoint
    @Test
    void shouldEndAnUnprovableCheckImmediatelyWithItsReason() {
        Instant heldSince = raiseAndLift();
        UUID id = enqueueScoped(workspace(), new RestoreScope.SourceTime(heldSince.minusSeconds(1)), "unprovable");
        script.put("unprovable", new CheckResult.Unprovable("history-hidden"));

        restoreChecks().runDue();

        assertThat(row(id))
                .containsEntry("state", "UNCERTAIN")
                .containsEntry("stop_reason", "RESTORE_UNPROVEN")
                .containsEntry("restore_outcome", "UNPROVEN")
                .containsEntry("restore_reason", "history-hidden")
                .containsEntry("checks", 1)
                .containsEntry("attempts", 0);
        assertThat(ends)
                .anyMatch(ended -> ended.id().equals(id) && ended.reason() == ActionStopReason.RESTORE_UNPROVEN);
    }

    @Test
    void shouldLeaseACheckForTenMinutes() {
        raiseAndLift();
        UUID id = enqueueScoped(
                workspace(), new RestoreScope.Target("work:" + UUID.randomUUID(), Instant.EPOCH), "found");
        Instant before = databaseTime("SELECT clock_timestamp()");

        claimCheck(id);

        Instant after = databaseTime("SELECT clock_timestamp()");
        assertThat(databaseTime("SELECT check_leased_until FROM agent_action WHERE id = ?", id))
                .isBetween(before.plusSeconds(600), after.plusSeconds(600));
    }

    @UnboundEntryPoint
    @Test
    void shouldReportTheOldestPendingCheckAgeAfterTheLiftEvenDuringBackoff() {
        raiseAndLift();
        jdbc.update("UPDATE restore_barrier SET held_since = now() - interval '7 hours' WHERE id = 1");
        UUID old = UUID.randomUUID();
        jdbc.update("""
            INSERT INTO agent_action (id, kind, lane_key, idempotency_key, delivery_key, state, payload, max_attempts,
                next_attempt_at, created_at, updated_at, restore_barrier_at, restore_outcome, check_after, wanted, seen)
            SELECT ?, 'EMAIL', ?, ?, ?, 'ADMITTED', '{}', 3, now(), held_since - interval '1 day',
                   now(), held_since, 'PENDING', now() + interval '15 minutes', 'PRESENT', 'NOTHING'
              FROM restore_barrier WHERE id = 1
            """, old, "lane:" + old, "restore:" + old + ":KNOWN", "task:v1:" + old);
        UUID recent = enqueueScoped(
                workspace(), new RestoreScope.Target("work:" + UUID.randomUUID(), Instant.EPOCH), "found");
        assertThat(row(recent)).containsEntry("restore_outcome", "PENDING");
        assertThat(barrier.isUp()).isFalse();

        var meters = new SimpleMeterRegistry();
        var gauges = GaugeFixtures.stored(meters, fixtureSql.first());
        new ActionBacklogSampler(
                repository,
                new ActionUncertainty(repository),
                context.getBean(ActionKinds.class),
                meters,
                gauges,
                context.getBean(OrganizationJobs.class));
        gauges.sample();

        assertThat(meters.get(CoreMetrics.RESTORE_CHECK_OLDEST_PENDING_SECONDS)
                        .gauge()
                        .value())
                .isBetween(25_200.0, 25_260.0);
    }

    /** A second removal finds nothing, so it needs no provider check. */
    @UnboundEntryPoint
    @Test
    void shouldRepeatARemovalOnlyAfterTheLift() {
        UUID id = enqueueIn(workspace(), FeedbackSendAction.RETRACT, "lane:" + UUID.randomUUID(), "repeats");
        raise(List.of(id));

        assertThat(row(id)).containsEntry("restore_outcome", "REPEATS");
        assertThat(store.claim(16, LEASE)).isEmpty();

        restoreChecks().runDue();
        assertThat(row(id)).as("no check decides it").containsEntry("restore_outcome", "REPEATS");
        assertThat(ActionTestSupport.confirmBarrier(context)).isTrue();
        jdbc.update("UPDATE agent_action SET next_attempt_at = now() WHERE id = ?", id);
        runNow(id);

        assertThat(executed).contains(id);
    }

    /** A reply is checked, but its removal needs no proof: a second delete finds nothing. */
    @Test
    void shouldRepeatTheRemovalOfASlackReplyWithoutACheck() {
        UUID id = actions.enqueue(removal());
        assertThat(row(id)).containsEntry("restore_outcome", null);
        raise(List.of(id));

        assertThat(row(id)).containsEntry("restore_outcome", "REPEATS");
        assertThat(row(actions.enqueue(removal())))
                .as("a removal that is asked for while the barrier is up")
                .containsEntry("restore_outcome", null);
        assertThat(ActionTestSupport.confirmBarrier(context)).isTrue();
    }

    private ActionRequest removal() {
        String key = "restore:" + UUID.randomUUID();
        return new ActionRequest(
                SlackMessageAdapter.REMOVE,
                workspace(),
                key,
                key,
                key,
                payload("removal"),
                null,
                3,
                null,
                null,
                RestoreScope.NotNeeded.INSTANCE,
                Wanted.GONE,
                null);
    }

    @UnboundEntryPoint
    @Test
    void shouldLiftWhenAnErasureDeletesAPendingAction() {
        UUID id = enqueue(SlackMessageAdapter.NOTICE, "lane:" + UUID.randomUUID(), "unreadable");
        raise(List.of(id));

        jdbc.update("DELETE FROM agent_action WHERE id = ?", id);
        restoreChecks().runDue();

        assertThat(ActionTestSupport.confirmBarrier(context)).isTrue();
        assertThat(barrier.isUp()).isFalse();
        assertThat(jdbc.queryForObject("SELECT lift_counts IS NOT NULL FROM restore_barrier", Boolean.class))
                .isTrue();
    }

    @Test
    void shouldRefuseAnEndedActionThatStillWaitsForItsCheck() {
        UUID id = enqueue(SlackMessageAdapter.NOTICE, "lane:" + UUID.randomUUID(), "found");
        raise(List.of(id));

        assertThatThrownBy(() -> jdbc.update(
                        "UPDATE agent_action SET state = 'CANCELLED', stop_reason = 'WITHDRAWN', payload = NULL,"
                                + " ended_at = now(), check_after = NULL WHERE id = ?",
                        id))
                .isInstanceOf(DataAccessException.class);
    }

    @Test
    void shouldRefuseAClaimOfAnActionThatWaitsForItsCheck() {
        UUID id = enqueue(SlackMessageAdapter.NOTICE, "lane:" + UUID.randomUUID(), "found");
        raise(List.of(id));

        // An older release does not know the barrier; the database still refuses its claim.
        assertThatThrownBy(() -> jdbc.update(
                        "UPDATE agent_action SET state = 'EXECUTING', lease_epoch = lease_epoch + 1,"
                                + " attempts = attempts + 1, leased_until = now() + interval '1 minute' WHERE id = ?",
                        id))
                .isInstanceOf(DataAccessException.class);
    }

    @Test
    void shouldEndAnActionThatHasNotStartedOnlyThroughARestoreCheck() {
        UUID id = enqueue(SlackMessageAdapter.NOTICE, "lane:" + UUID.randomUUID(), "found");

        assertThatThrownBy(() -> jdbc.update(
                        "UPDATE agent_action SET state = 'DONE', seen = wanted, stop_reason = 'COMPLETED', payload = NULL,"
                                + " ended_at = now() WHERE id = ?",
                        id))
                .isInstanceOf(DataAccessException.class);
        assertThatThrownBy(() -> jdbc.update(
                        "UPDATE agent_action SET state = 'UNCERTAIN', seen = 'UNKNOWN',"
                                + " stop_reason = 'WRITE_UNCONFIRMED', payload = NULL,"
                                + " ended_at = now() WHERE id = ?",
                        id))
                .isInstanceOf(DataAccessException.class);
        assertThatThrownBy(() -> jdbc.update(
                        "UPDATE agent_action SET state = 'UNCERTAIN', seen = 'UNKNOWN',"
                                + " stop_reason = 'RESTORE_UNPROVEN', payload = NULL,"
                                + " ended_at = now() WHERE id = ?",
                        id))
                .isInstanceOf(DataAccessException.class);
        // A write that names the outcome itself is still not a check: only a pending action is suppressed.
        assertThatThrownBy(() -> jdbc.update(
                        "UPDATE agent_action SET state = 'UNCERTAIN', seen = 'UNKNOWN',"
                                + " stop_reason = 'RESTORE_UNPROVEN', payload = NULL,"
                                + " ended_at = now(), restore_barrier_at = now(), restore_outcome = 'SUPPRESSED'"
                                + " WHERE id = ?",
                        id))
                .isInstanceOf(DataAccessException.class);
    }

    @UnboundEntryPoint
    @Test
    void shouldSettleFoundWhenAWriteStartedBeforeTheRaiseSucceeds() {
        UUID id = enqueue(SlackMessageAdapter.NOTICE, "lane:" + UUID.randomUUID(), "found");
        ActionStore.Claim attempt = beginWrite(id);
        raise(List.of(id));

        assertThat(row(id)).containsEntry("state", "EXECUTING").containsEntry("restore_outcome", "PENDING");
        assertThat(checks.claim(RestoreChecks.SLOTS, RestoreChecks.LEASE))
                .noneMatch(claim -> claim.id().equals(id));
        restoreChecks().runDue();
        assertThat(row(id)).containsEntry("restore_outcome", "PENDING").containsEntry("checks", 0);
        assertThat(barrier.isUp()).isTrue();

        assertThat(store.settle(attempt, new ActionResult.Done("message-1"), ends::add))
                .isPresent();

        assertThat(row(id))
                .containsEntry("state", "DONE")
                .containsEntry("restore_outcome", "FOUND")
                .containsEntry("readback_ref", "message-1")
                .containsEntry("attempts", 1)
                .containsEntry("checks", 0);
        restoreChecks().runDue();
        assertThat(ActionTestSupport.confirmBarrier(context)).isTrue();
        assertThat(barrier.isUp()).isFalse();
        assertThat(row(id)).containsEntry("checks", 0);
        assertThat(store.claim(id, LEASE)).isEmpty();
        assertThat(ends).filteredOn(ended -> ended.id().equals(id)).hasSize(1);
    }

    @Test
    void shouldSendOnceAfterTheLiftWhenTheBarrierRefusesTheWrite() {
        UUID id = enqueue(SlackMessageAdapter.NOTICE, "lane:" + UUID.randomUUID(), "absent");
        ActionStore.Claim attempt = claimNow(id);
        raise(List.of(id));

        assertThat(executor().run(attempt)).isEqualTo(new ActionResult.Cancelled(ActionStopReason.SILENCED));

        assertPendingThenSentOnce(id, false);
    }

    /** Each result, and whether the write of the attempt may have reached the provider then. */
    private static List<Arguments> unconfirmedResults() {
        return List.of(
                Arguments.of(new ActionResult.Failed(ActionStopReason.REJECTED), false),
                Arguments.of(new ActionResult.Cancelled(ActionStopReason.WITHDRAWN), false),
                Arguments.of(new ActionResult.Retry(Duration.ZERO), false),
                Arguments.of(new ActionResult.NotWritten(Duration.ZERO), false),
                Arguments.of(new ActionResult.Uncertain(ActionStopReason.WRITE_UNCONFIRMED), true),
                Arguments.of(new ActionResult.Reread(Duration.ZERO), true),
                Arguments.of(new ActionResult.Defer(Duration.ZERO), true));
    }

    @ParameterizedTest
    @MethodSource("unconfirmedResults")
    void shouldCheckThenSendOnceWhenTheLastAttemptCannotConfirmDelivery(ActionResult result, boolean marked) {
        UUID id = actions.enqueue(ActionRequest.keyedByIdempotency(
                SlackMessageAdapter.NOTICE,
                workspace(),
                "lane:" + UUID.randomUUID(),
                "restore:" + UUID.randomUUID() + ":KNOWN",
                payload("absent"),
                new ActionRequest.Options(null, 1, null, null, fixtureScope(SlackMessageAdapter.NOTICE))));
        ActionStore.Claim attempt = beginWrite(id);
        raise(List.of(id));

        assertThat(store.settle(attempt, result, ends::add)).isPresent();

        assertPendingThenSentOnce(id, marked);
    }

    /** The check can answer before the wait of the last attempt is over, and then the next claim comes early. */
    @Test
    void shouldEndTheWaitOfAnActionThatIsClaimedAfterAnEarlyCheck() {
        UUID id = actions.enqueue(ActionRequest.keyedByIdempotency(
                SlackMessageAdapter.NOTICE,
                workspace(),
                "lane:" + UUID.randomUUID(),
                "restore:" + UUID.randomUUID() + ":KNOWN",
                payload("absent"),
                new ActionRequest.Options(null, 1, null, null, fixtureScope(SlackMessageAdapter.NOTICE))));
        ActionStore.Claim attempt = beginWrite(id);
        raise(List.of(id));
        assertThat(store.settle(attempt, new ActionResult.Reread(Duration.ofMinutes(5)), ends::add))
                .isPresent();
        script.put("absent", new CheckResult.Absent());
        restoreChecks().run(claimCheck(id));
        assertThat(ActionTestSupport.confirmBarrier(context)).isTrue();
        String waits = "SELECT next_attempt_at > updated_at FROM agent_action WHERE id = ?";
        assertThat(jdbc.queryForObject(waits, Boolean.class, id)).isTrue();

        assertThat(store.claim(1000, LEASE)).extracting(ActionStore.Claim::id).contains(id);

        assertThat(jdbc.queryForObject(waits, Boolean.class, id)).isFalse();
    }

    @Test
    void shouldTellACheckThatAnUnknownRowMayHaveWrittenWhenItHasNoMark() {
        UUID id = enqueue(SlackMessageAdapter.NOTICE, "lane:" + UUID.randomUUID(), "found");
        jdbc.update("UPDATE agent_action SET seen = 'UNKNOWN' WHERE id = ?", id);
        raise(List.of(id));

        assertThat(claimCheck(id).mayHaveWritten()).isTrue();
    }

    /** A write that may exist keeps its mark through the check, so the attempt after the lift reads first. */
    private void assertPendingThenSentOnce(UUID id, boolean marked) {
        String waiting = marked ? "EXECUTING" : "ADMITTED";
        assertThat(row(id))
                .containsEntry("state", waiting)
                .containsEntry("restore_outcome", "PENDING")
                .containsEntry("stop_reason", null)
                .containsEntry("attempts", 0)
                .containsEntry("checks", 0);
        assertThat(jdbc.queryForObject("""
                SELECT check_after <= clock_timestamp() AND (leased_until IS NOT NULL) = ?
                       AND (write_started_at IS NOT NULL) = ?
                       AND payload IS NOT NULL AND ended_at IS NULL FROM agent_action WHERE id = ?
                """, Boolean.class, marked, marked, id)).isTrue();
        assertThat(ends).noneMatch(ended -> ended.id().equals(id));
        assertThat(executed).doesNotContain(id);
        script.put("absent", new CheckResult.Absent());
        var check = claimCheck(id);
        assertThat(check.mayHaveWritten()).isEqualTo(marked);
        restoreChecks().run(check);

        assertThat(row(id))
                .containsEntry("state", waiting)
                .containsEntry("restore_outcome", "ABSENT")
                .containsEntry("checks", 1);
        assertThat(store.claim(id, LEASE)).isEmpty();
        assertThat(ActionTestSupport.confirmBarrier(context)).isTrue();

        String lane = jdbc.queryForObject("SELECT lane_key FROM agent_action WHERE id = ?", String.class, id);
        var next = ActionTestSupport.claim(jdbc, Objects.requireNonNull(lane)).orElseThrow();
        assertThat(next.writeStarted()).isEqualTo(marked);
        executor().run(next);
        assertThat(store.claim(id, LEASE)).isEmpty();
        assertThat(row(id))
                .containsEntry("state", "DONE")
                .containsEntry("stop_reason", "COMPLETED")
                .containsEntry("restore_outcome", "ABSENT")
                .containsEntry("attempts", 1);
        assertThat(executed).containsExactly(id);
        assertThat(ends).filteredOn(ended -> ended.id().equals(id)).hasSize(1);
    }

    @ParameterizedTest
    @CsvSource({"RETRY, ADMITTED", "REREAD, EXECUTING"})
    void shouldKeepTheNormalWaitWhenAnotherAttemptRemains(String result, String state) {
        UUID id = enqueue(SlackMessageAdapter.NOTICE, "lane:" + UUID.randomUUID(), "found");
        ActionStore.Claim attempt = beginWrite(id);
        raise(List.of(id));
        ActionResult wait = "RETRY".equals(result)
                ? new ActionResult.Retry(Duration.ofMinutes(1))
                : new ActionResult.Reread(Duration.ofMinutes(1));

        assertThat(store.settle(attempt, wait, ends::add)).isPresent();

        assertThat(row(id))
                .containsEntry("state", state)
                .containsEntry("restore_outcome", "PENDING")
                .containsEntry("attempts", 1);
        assertThat(jdbc.queryForObject(
                        "SELECT next_attempt_at > clock_timestamp() FROM agent_action WHERE id = ?", Boolean.class, id))
                .isTrue();
        assertThat(ends).noneMatch(ended -> ended.id().equals(id));
    }

    @Test
    void shouldEndOnceWhenALateConfirmationBeatsTheClaimedCheck() {
        UUID id = enqueue(SlackMessageAdapter.NOTICE, "lane:" + UUID.randomUUID(), "found");
        ActionStore.Claim attempt = beginWrite(id);
        raise(List.of(id));
        jdbc.update("UPDATE agent_action SET leased_until = now() - interval '1 second' WHERE id = ?", id);
        var check = claimCheck(id);

        assertThat(store.settle(attempt, new ActionResult.Done("attempt-ref"), ends::add))
                .isPresent();
        assertThat(checks.settle(check, new CheckResult.Found("check-ref"), () -> {}, ends::add))
                .isEmpty();

        assertThat(row(id))
                .containsEntry("state", "DONE")
                .containsEntry("restore_outcome", "FOUND")
                .containsEntry("readback_ref", "attempt-ref")
                .containsEntry("checks", 1);
        assertThat(jdbc.queryForObject("""
                SELECT check_after IS NULL AND check_token IS NULL AND check_leased_until IS NULL
                  FROM agent_action WHERE id = ?
                """, Boolean.class, id)).isTrue();
        assertThat(ends).filteredOn(ended -> ended.id().equals(id)).hasSize(1);
    }

    @UnboundEntryPoint
    @Test
    void shouldCheckALeaseThatTheRestoreBroughtBackOnlyOnceItRunsOut() {
        UUID id = enqueue(SlackMessageAdapter.NOTICE, "lane:" + UUID.randomUUID(), "found");
        script.put("found", new CheckResult.Found("message-1"));
        // The restored attempt is gone: nothing ends the action under this lease.
        claimNow(id);
        raise(List.of(id));

        restoreChecks().runDue();
        assertThat(row(id))
                .containsEntry("state", "EXECUTING")
                .containsEntry("restore_outcome", "PENDING")
                .containsEntry("checks", 0);

        jdbc.update("UPDATE agent_action SET leased_until = now() - interval '1 second' WHERE id = ?", id);
        restoreChecks().runDue();

        assertThat(row(id))
                .containsEntry("state", "DONE")
                .containsEntry("restore_outcome", "FOUND")
                .containsEntry("readback_ref", "message-1")
                .containsEntry("checks", 1);
        assertThat(executed).isEmpty();
    }

    @UnboundEntryPoint
    @Test
    void shouldCheckARereadOnlyAfterItsWait() {
        UUID id = enqueue(SlackMessageAdapter.NOTICE, "lane:" + UUID.randomUUID(), "absent");
        script.put("absent", new CheckResult.Absent());
        ActionStore.Claim attempt = claimNow(id);
        assertThat(store.settle(attempt, new ActionResult.Reread(Duration.ofMinutes(5)), ended -> {}))
                .isPresent();
        raise(List.of(id));

        restoreChecks().runDue();
        assertThat(row(id))
                .containsEntry("state", "EXECUTING")
                .containsEntry("restore_outcome", "PENDING")
                .containsEntry("checks", 0);

        jdbc.update("UPDATE agent_action SET leased_until = now() - interval '1 second' WHERE id = ?", id);
        restoreChecks().runDue();

        assertThat(row(id))
                .containsEntry("state", "EXECUTING")
                .containsEntry("restore_outcome", "ABSENT")
                .containsEntry("checks", 1);
    }

    @UnboundEntryPoint
    @Test
    void shouldSuppressAnEmailUnderALiveLeaseOnlyOnceTheLeaseRunsOut() {
        UUID id = enqueue(EmailAdapter.KIND, "lane:" + UUID.randomUUID(), "email");
        claimNow(id);
        raise(List.of(id));

        assertThat(checks.findSuppressible(1000)).doesNotContain(id);
        restoreChecks().runDue();
        assertThat(row(id)).containsEntry("state", "EXECUTING").containsEntry("restore_outcome", "PENDING");

        jdbc.update("UPDATE agent_action SET leased_until = now() - interval '1 second' WHERE id = ?", id);
        assertThat(checks.findSuppressible(1000)).contains(id);
        restoreChecks().runDue();

        assertThat(row(id))
                .containsEntry("state", "UNCERTAIN")
                .containsEntry("stop_reason", "RESTORE_UNPROVEN")
                .containsEntry("restore_outcome", "SUPPRESSED");
    }

    @Test
    void shouldRefuseACheckThatEndsAnActionUnderALiveLease() {
        UUID id = enqueue(SlackMessageAdapter.NOTICE, "lane:" + UUID.randomUUID(), "found");
        claimNow(id);
        raise(List.of(id));
        // A check claimed by a release without the lease rule holds a token.
        jdbc.update(
                "UPDATE agent_action SET check_token = gen_random_uuid(),"
                        + " check_leased_until = now() + interval '10 minutes' WHERE id = ?",
                id);

        assertThatThrownBy(() -> jdbc.update(
                        "UPDATE agent_action SET state = 'DONE', seen = wanted, stop_reason = 'COMPLETED', restore_outcome = 'FOUND',"
                                + " check_after = NULL, check_leased_until = NULL, check_token = NULL, payload = NULL,"
                                + " leased_until = NULL, ended_at = now() WHERE id = ?",
                        id))
                .isInstanceOf(DataAccessException.class)
                .hasMessageContaining("a restore check cannot end an action under a live lease");
    }

    private UUID enqueue(ActionKind kind, String lane, String n) {
        return actions.enqueue(request(kind, lane, n));
    }

    private OutboundEgressGuard guard() {
        return EgressGuards.behind(barrier);
    }

    private ActionStore.Claim beginWrite(UUID id) {
        ActionStore.Claim attempt = claimNow(id);
        assertThat(store.beginWrite(attempt, ActionExecutor.WRITE_MARGIN, () -> true, () -> true))
                .isTrue();
        guard().requireDeliveryAllowed("slack-notice");
        return attempt;
    }

    /** Takes the action under a fresh lease, as an attempt that runs when the barrier rises. */
    private ActionStore.Claim claimNow(UUID id) {
        jdbc.update("UPDATE agent_action SET next_attempt_at = now() WHERE id = ?", id);
        return store.claim(id, LEASE).orElseThrow();
    }

    private UUID enqueueScoped(long workspaceId, RestoreScope scope, String n) {
        return actions.enqueue(scopedRequest(
                scope instanceof RestoreScope.SourceTime ? SlackMessageAdapter.NOTICE : ActionTestSupport.WORK_COMMENT,
                workspaceId,
                scope,
                n,
                null));
    }

    private static ActionRequest scopedRequest(
            ActionKind kind, @Nullable Long workspaceId, RestoreScope scope, String n, @Nullable Instant expiresAt) {
        return scopedRequest(kind, fixtureOperation(kind), workspaceId, scope, n, expiresAt);
    }

    private static ActionRequest scopedRequest(
            ActionKind kind,
            @Nullable FeedbackSendAction operation,
            @Nullable Long workspaceId,
            RestoreScope scope,
            String n,
            @Nullable Instant expiresAt) {
        return ActionRequest.keyedByIdempotency(
                kind,
                workspaceId,
                "lane:" + UUID.randomUUID(),
                "restore:" + UUID.randomUUID() + ":KNOWN",
                kind.equals(IntegrationOutbox.KIND) ? undo().put("n", n) : payload(n),
                new ActionRequest.Options(null, 3, expiresAt, null, scope, operation));
    }

    private Instant raiseAndLift() {
        raise(List.of());
        assertThat(ActionTestSupport.confirmBarrier(context)).isTrue();
        return databaseTime("SELECT held_since FROM restore_barrier WHERE id = 1");
    }

    private Instant databaseTime(String sql, Object... args) {
        return Objects.requireNonNull(
                jdbc.queryForObject(sql, (rs, rowNum) -> rs.getTimestamp(1).toInstant(), args));
    }

    private RestoreCheckStore.CheckClaim claimCheck(UUID id) {
        return checks.claim(RestoreChecks.SLOTS, RestoreChecks.LEASE).stream()
                .filter(claim -> claim.id().equals(id))
                .findFirst()
                .orElseThrow();
    }

    private boolean targetRead(long workspaceId, String target, Instant heldSince) {
        return Boolean.TRUE.equals(
                jdbc.queryForObject("""
                    SELECT EXISTS (SELECT 1 FROM restore_target_read
                     WHERE workspace_id = ? AND provider_target = ? AND barrier_held_since = ?)
                    """, Boolean.class, workspaceId, target, Timestamp.from(heldSince)));
    }

    private List<UUID> kept(String key) {
        return jdbc.queryForList("SELECT id FROM agent_action WHERE idempotency_key = ?", UUID.class, key).stream()
                .map(Objects::requireNonNull)
                .toList();
    }

    private void assertPending(String key) {
        assertThat(row(kept(key).getFirst())).containsEntry("restore_outcome", "PENDING");
    }

    private UUID enqueueIn(long workspaceId, FeedbackSendAction operation, String lane, String n) {
        return actions.enqueue(ActionRequest.keyedByIdempotency(
                ActionTestSupport.WORK_COMMENT,
                workspaceId,
                lane,
                "restore:" + UUID.randomUUID() + ":KNOWN",
                payload(n),
                new ActionRequest.Options(null, 3, null, null, fixtureScope(operation), operation)));
    }

    @Test
    void shouldEndAnUnreadableCheckAndSendItsValidNeighbourAfterTheLift() {
        var payload = JsonNodeFactory.instance.objectNode().put("choice", "RETIRED_VALUE");
        var unreadable = actions.enqueue(ActionRequest.keyedByIdempotency(
                SlackMessageAdapter.NOTICE,
                workspace(),
                "unreadable:" + UUID.randomUUID(),
                "unreadable:" + UUID.randomUUID(),
                payload,
                new ActionRequest.Options(null, 3, null, null, fixtureScope(SlackMessageAdapter.NOTICE))));
        var valid = actions.enqueue(request(SlackMessageAdapter.NOTICE, "valid:" + UUID.randomUUID(), "absent"));
        script.put("absent", new CheckResult.Absent());
        raise(List.of(unreadable, valid));

        var worker = restoreChecks();
        var claimed = checks.claim(RestoreChecks.SLOTS, RestoreChecks.LEASE);
        worker.run(claimed.stream()
                .filter(claim -> claim.id().equals(unreadable))
                .findFirst()
                .orElseThrow());
        assertThat(row(unreadable))
                .containsEntry("restore_outcome", "UNPROVEN")
                .containsEntry("restore_reason", CheckResult.UNREADABLE_CONTENT)
                .containsEntry("attempts", 0);
        worker.run(claimed.stream()
                .filter(claim -> claim.id().equals(valid))
                .findFirst()
                .orElseThrow());
        assertThat(ActionTestSupport.confirmBarrier(context)).isTrue();
        runNow(valid);
        assertThat(executed).contains(valid).doesNotContain(unreadable);
    }

    private ActionRequest request(ActionKind kind, String lane, String n) {
        return ActionRequest.keyedByIdempotency(
                kind,
                kind.instanceLevel() ? null : workspace(),
                lane,
                "restore:" + UUID.randomUUID() + ":KNOWN",
                payload(n),
                new ActionRequest.Options(null, 3, null, null, fixtureScope(kind)));
    }

    private static ObjectNode payload(String n) {
        return JsonNodeFactory.instance.objectNode().put("n", n);
    }

    /** Carries out one action now, as the executor would, so that no row of another test runs. */
    private void runNow(UUID id) {
        var claim = store.claim(id, LEASE).orElseThrow();
        fixtureSql.asCaller(executor()).run(claim);
    }

    private long workspace() {
        return workspace(WORKSPACE);
    }

    private long workspace(long id) {
        Long existing = jdbc.queryForObject("SELECT count(*) FROM workspace WHERE id = ?", Long.class, id);
        if (existing == null || existing == 0) jdbc.update("""
            INSERT INTO workspace (id, slug, display_name, account_login, account_type, status)
            VALUES (?, ?, 'Restore barrier', ?, 'ORG', 'ACTIVE')
            """, id, "restore-barrier-" + id, "restore-barrier-" + id);
        return id;
    }

    private Map<String, @Nullable Object> row(UUID id) {
        return jdbc.queryForMap("""
            SELECT state, stop_reason, readback_ref, attempts, restore_outcome, restore_reason, checks
              FROM agent_action WHERE id = ?
            """, id);
    }
}

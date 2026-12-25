package de.tum.cit.aet.hephaestus.mentor.runtime;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import de.tum.cit.aet.hephaestus.accounts.auth.domain.Account;
import de.tum.cit.aet.hephaestus.accounts.auth.domain.AccountRepository;
import de.tum.cit.aet.hephaestus.accounts.auth.domain.Identity;
import de.tum.cit.aet.hephaestus.accounts.auth.domain.IdentityRepository;
import de.tum.cit.aet.hephaestus.accounts.identity.IdentityProvider;
import de.tum.cit.aet.hephaestus.accounts.identity.IdentityProviderFixtures;
import de.tum.cit.aet.hephaestus.accounts.identity.IdentityProviderRepository;
import de.tum.cit.aet.hephaestus.accounts.identity.spi.IdentityProviderType;
import de.tum.cit.aet.hephaestus.accounts.privacy.spi.OwnerScope;
import de.tum.cit.aet.hephaestus.accounts.privacy.spi.PersonDataCopyFence;
import de.tum.cit.aet.hephaestus.accounts.privacy.spi.Removals;
import de.tum.cit.aet.hephaestus.agentruns.run.personal.PersonalModelAdmission;
import de.tum.cit.aet.hephaestus.delivery.action.ActionRevisions;
import de.tum.cit.aet.hephaestus.delivery.action.AgentActions;
import de.tum.cit.aet.hephaestus.mentor.metrics.MentorMetrics;
import de.tum.cit.aet.hephaestus.mentor.runtime.MentorAttempt.WorkClass;
import de.tum.cit.aet.hephaestus.mentor.spi.Admission;
import de.tum.cit.aet.hephaestus.mentor.spi.Audience;
import de.tum.cit.aet.hephaestus.mentor.spi.AuthorityScope;
import de.tum.cit.aet.hephaestus.mentor.spi.BasisRef;
import de.tum.cit.aet.hephaestus.mentor.spi.Binding;
import de.tum.cit.aet.hephaestus.mentor.spi.EffectKind;
import de.tum.cit.aet.hephaestus.mentor.spi.IngressEnvelope;
import de.tum.cit.aet.hephaestus.mentor.spi.IngressKind;
import de.tum.cit.aet.hephaestus.mentor.spi.MentorAuthorization;
import de.tum.cit.aet.hephaestus.mentor.spi.MentorEvidenceBasis;
import de.tum.cit.aet.hephaestus.mentor.spi.MentorSourceEvidence;
import de.tum.cit.aet.hephaestus.mentor.spi.MessageRef;
import de.tum.cit.aet.hephaestus.mentor.spi.Producer;
import de.tum.cit.aet.hephaestus.mentor.spi.ProviderEventKey;
import de.tum.cit.aet.hephaestus.mentor.spi.ReplyCoverage;
import de.tum.cit.aet.hephaestus.mentor.spi.Route;
import de.tum.cit.aet.hephaestus.mentor.spi.ScopeStamp;
import de.tum.cit.aet.hephaestus.mentor.spi.Transport;
import de.tum.cit.aet.hephaestus.mentor.spi.VerifiedActor;
import de.tum.cit.aet.hephaestus.testconfig.BaseIntegrationTest;
import de.tum.cit.aet.hephaestus.testconfig.PostgreSQLTestContainer;
import de.tum.cit.aet.hephaestus.testconfig.WorkspaceTestFixtures;
import de.tum.cit.aet.hephaestus.workspaces.WorkspaceRepository;
import de.tum.cit.aet.hephaestus.workspaces.spi.WorkspaceLocks;
import io.micrometer.core.instrument.MeterRegistry;
import java.sql.DriverManager;
import java.sql.Timestamp;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.ThreadLocalRandom;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.support.StaticListableBeanFactory;
import org.springframework.dao.CannotAcquireLockException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.SingleConnectionDataSource;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * B3: a person's effect intents. Intake writes a question's receipt and, once per person and binding, the notice; the
 * commit writes the one terminal effect; an eligible contact decision writes an unprompted notice. Each intent is one
 * effect row and one outbox action keyed by the effect key, and a replay adds neither.
 *
 * <p>C6: each key is a delivery key derived from the question's source key, an answer covers its source in the commit,
 * and a source that another post answers gets no second answer: not at the commit and not at the claim.
 */
class MentorEffectIntentsIntegrationTest extends BaseIntegrationTest {
    private static final Duration LEASE = Duration.ofMinutes(2);

    @Autowired
    private MentorSourceRepository rows;

    @Autowired
    private WorkspaceLocks workspaceLocks;

    @Autowired
    private MentorAttemptRepository attemptRows;

    @Autowired
    private MentorReviewSignals signals;

    @Autowired
    private ReviewEndings endings;

    @Autowired
    private ExhaustedClaims exhausted;

    @Autowired
    private MentorSourceEvidence sourceEvidence;

    @Autowired
    private MentorEffectRepository effectRows;

    @Autowired
    private MentorPlaceRepository places;

    @Autowired
    private AgentActions actions;

    @Autowired
    private ActionRevisions revisions;

    @Autowired
    private Clock clock;

    @Autowired
    private PersonDataCopyFence copies;

    @Autowired
    private Removals removals;

    @Autowired
    private OwnerScope owners;

    @Autowired
    private PlatformTransactionManager transactions;

    @Autowired
    private ReplyCoverage coverage;

    @Autowired
    private ReplyCoverageRepository coverageRows;

    @Autowired
    private MeterRegistry meters;

    @Autowired
    private JdbcTemplate jdbc;

    @Autowired
    private WorkspaceRepository workspaces;

    @Autowired
    private AccountRepository accounts;

    @Autowired
    private IdentityRepository identities;

    @Autowired
    private IdentityProviderRepository providers;

    /** The table owner, which row-level security does not limit. */
    private final JdbcTemplate owner = PostgreSQLTestContainer.ownerJdbc();

    private final long binding = ThreadLocalRandom.current().nextLong(1_000_000, Long.MAX_VALUE);
    private long workspace;
    private long account;
    private MentorIntake intake;
    private MentorAttempts attempts;
    /** The writer, with the same authorization port as intake and the commit. */
    private MentorEffects effects;

    private MentorEvidenceBasis evidence;
    /** What the authorization port answers for a stored stamp; false is a revoke. */
    private volatile boolean authorized = true;
    /** Whether a writer holds an authority guard through every read of a recheck. */
    private volatile boolean busy;
    /** Whether the personal grant that the stamp names has ended, while every other guard holds. */
    private volatile boolean grantEnded;

    @BeforeEach
    void setUp() {
        workspace = Objects.requireNonNull(workspaces
                .saveAndFlush(WorkspaceTestFixtures.activeWorkspace("mentor-intents-" + UUID.randomUUID()))
                .getId());
        account = linkedAccount();
        MentorAuthorization authorization = mock(MentorAuthorization.class);
        when(authorization.captureSlack(any(), any(), any())).thenAnswer(call -> {
            VerifiedActor actor = call.getArgument(0);
            Binding where = call.getArgument(1);
            return new MentorAuthorization.Capture.Stamped(new ScopeStamp(
                    Objects.requireNonNull(actor.linkedAccountId()),
                    3,
                    5,
                    7,
                    new AuthorityScope.Slack(where.workspaceId(), where.connectionId(), 13, actor.nativeActorId())));
        });
        when(authorization.recheck(any(), any()))
                .thenAnswer(call -> busy
                        ? MentorAuthorization.Recheck.BUSY
                        : !authorized
                                ? MentorAuthorization.Recheck.STALE
                                : grantEnded
                                        ? MentorAuthorization.Recheck.GRANT_ENDED
                                        : MentorAuthorization.Recheck.CURRENT);
        evidence = mock(MentorEvidenceBasis.class);
        when(evidence.isCurrentForAttempt(any(), any(), any(), any(), anyLong()))
                .thenReturn(true);
        effects = new MentorEffects(
                effectRows, places, actions, revisions, authorization, coverage, coverageRows, meters, clock);
        // No personal admission is wired, so a prepare refuses the route and the question gets its fixed failure.
        var rules = new MessageKindRules(
                authorization,
                new StaticListableBeanFactory(Map.of("basis", evidence)).getBeanProvider(MentorEvidenceBasis.class),
                new StaticListableBeanFactory().getBeanProvider(PersonalModelAdmission.class),
                mock(PersonalTurnCommitments.class),
                effects);
        intake = new MentorIntake(
                rows, removals, owners, authorization, effects, mock(MentorTeamAttempts.class), Clock.systemUTC());
        attempts = new MentorAttempts(
                attemptRows,
                copies,
                workspaceLocks,
                removals,
                owners,
                authorization,
                sourceEvidence,
                List.of(rules),
                signals,
                exhausted,
                endings);
    }

    @Test
    void shouldWriteTheNoticeWithAPersonsFirstQuestionOnABindingAndADelayedReceiptWithALaterOne() {
        String message = message();
        UUID request = ask(message);

        String noticeKey = noticeKey();
        var notice = effect(noticeKey);
        assertThat(notice)
                .containsEntry("kind", "RETENTION_NOTICE")
                .containsEntry("request_id", null)
                .containsEntry("delivery_generation", null)
                .containsEntry("outcome", null);
        assertThat(action(noticeKey))
                .containsEntry("id", notice.get("action_id"))
                .containsEntry("kind", "MENTOR_EFFECT")
                .containsEntry("state", "ADMITTED")
                .as("no answer that waits for the notice can be ahead of it in its lane")
                .containsEntry("lane_key", "mentor-notice:" + binding + ":" + account)
                .containsEntry(
                        "effect_id", Objects.requireNonNull(notice.get("id")).toString());

        var receipt = effect(receiptKey(message));
        assertThat(receipt)
                .containsEntry("kind", "RECEIPT")
                .containsEntry("request_id", request)
                .containsEntry("request_version", 1)
                .containsEntry("delivery_generation", 0L)
                .containsEntry("outcome", "REFUSED")
                .containsEntry("outcome_reason", "SUPPRESSED")
                .containsEntry("action_id", null);
        assertThat(receipt.get("route_fingerprint"))
                .isEqualTo(new Route(
                                Transport.SLACK,
                                "T" + binding,
                                "D" + binding,
                                null,
                                message,
                                workspace,
                                binding,
                                account,
                                "U" + account)
                        .fingerprint());
        assertThat(actionCount(receiptKey(message))).isZero();

        String later = message();
        ask(later);

        String key = receiptKey(later);
        var delayed = effect(key);
        assertThat(delayed)
                .containsEntry("kind", "RECEIPT")
                .containsEntry("outcome", null)
                .doesNotContainKey("marker");
        var action = action(key);
        assertThat(action).containsEntry("id", delayed.get("action_id")).containsEntry("state", "ADMITTED");
        assertThat(((Timestamp) Objects.requireNonNull(action.get("next_attempt_at"))).toInstant())
                .isAfter(Instant.now().plus(MentorEffects.RECEIPT_DELAY).minusSeconds(5));
        assertThat(owner.queryForObject(
                        "SELECT delivery_key FROM agent_action WHERE workspace_id = ? AND idempotency_key = ?",
                        String.class,
                        workspace,
                        key))
                .as("the effect key is the action's delivery key")
                .isEqualTo(key)
                .startsWith("slack:v1:");
        assertThat(owner.queryForObject(
                        "SELECT count(*) FROM mentor_effect WHERE account_id = ? AND kind = 'RETENTION_NOTICE'",
                        Integer.class,
                        account))
                .as("no second notice")
                .isEqualTo(1);
    }

    /** The notice ends in each undelivered way, an erasure deletes one, and the last one is delivered and stays. */
    @Test
    void shouldWriteANewNoticeUntilOneIsDelivered() {
        ask(message());
        String key = noticeKey();
        for (String outcome : List.of("REFUSED", "EXPIRED", "UNCONFIRMED")) {
            Object ended = effect(key).get("id");
            endNotice(key, outcome);

            String message = message();
            ask(message);

            assertANewNotice(outcome, ended);
            assertThat(effect(receiptKey(message)))
                    .as("after %s, the new notice is the question's receipt", outcome)
                    .containsEntry("outcome", "REFUSED")
                    .containsEntry("outcome_reason", "SUPPRESSED")
                    .containsEntry("action_id", null);
        }

        Object erased = effect(key).get("id");
        endNoticeAction(key);
        owner.update("DELETE FROM mentor_effect WHERE account_id = ? AND effect_key = ?", account, key);
        ask(message());
        assertANewNotice("an erasure", erased);

        Object delivered = effect(key).get("id");
        endNotice(key, "DELIVERED");
        String message = message();
        ask(message);

        assertThat(effect(key)).containsEntry("id", delivered).containsEntry("outcome", "DELIVERED");
        assertThat(effect(receiptKey(message)))
                .as("the delayed receipt beside a delivered notice")
                .containsEntry("outcome", null);
        assertThat(actionCount(receiptKey(message))).isOne();
    }

    private void assertANewNotice(String after, @Nullable Object ended) {
        var notice = effect(noticeKey());
        assertThat(notice.get("id")).as("the notice after %s", after).isNotEqualTo(ended);
        assertThat(notice).as("the notice after %s", after).containsEntry("outcome", null);
        assertThat(action(noticeKey()))
                .as("the notice's action after %s", after)
                .containsEntry("id", notice.get("action_id"))
                .containsEntry("state", "ADMITTED")
                .containsEntry(
                        "effect_id", Objects.requireNonNull(notice.get("id")).toString());
    }

    @Test
    void shouldWriteOneTerminalEffectThatCoversItsSourceAndSuppressAnUnsentReceiptWhenAnAnswerCommits() {
        String message = message();
        UUID request = ask(message);
        var basis = new BasisRef(UUID.randomUUID());

        assertThat(answer(request, new Outcome.Answered(basis, "Use a guard clause.")))
                .isEqualTo(new CommitResult.Settled(MentorAttempt.EndReason.ANSWERED, MentorRequest.State.ANSWERED));

        String key = answerKey(message);
        var terminal = effect(key);
        var receipt = effect(receiptKey(message));
        assertThat(terminal)
                .containsEntry("kind", "ANSWER")
                .containsEntry("request_id", request)
                .containsEntry("request_version", 1)
                .containsEntry("delivery_generation", 0L)
                .containsEntry("basis_id", basis.id())
                .containsEntry("route_fingerprint", receipt.get("route_fingerprint"))
                .containsEntry("outcome", null);
        var action = action(key);
        assertThat(action)
                .containsEntry("id", terminal.get("action_id"))
                .containsEntry("kind", "MENTOR_EFFECT")
                .containsEntry("lane_key", "mentor-effect:" + binding + ":" + account)
                .containsEntry(
                        "effect_id", Objects.requireNonNull(terminal.get("id")).toString());
        assertThat(actionCount(key)).isEqualTo(1);
        assertThat(coverage(message))
                .as("the answer covers its source with its own key")
                .containsEntry("delivery_key", key)
                .containsEntry("request_id", request)
                .containsEntry("account_id", account);

        String unsent = message();
        UUID second = ask(unsent);
        assertThat(effect(receiptKey(unsent))).as("before the answer").containsEntry("outcome", null);
        answer(second, personalAnswer());
        assertThat(effect(receiptKey(unsent)))
                .as("a receipt that was not sent")
                .containsEntry("outcome", "REFUSED")
                .containsEntry("outcome_reason", "SUPPRESSED");

        String ran = message();
        UUID third = ask(ran);
        owner.update("UPDATE agent_action SET attempts = 1 WHERE idempotency_key = ?", receiptKey(ran));
        answer(third, personalAnswer());
        assertThat(effect(receiptKey(ran)))
                .as("a receipt whose action already ran")
                .containsEntry("outcome", null);
        assertThat(effect(answerKey(ran))).containsEntry("kind", "ANSWER");

        // An ended personal grant is no refusal: the answer from the default list commits, and its effect is written.
        String ungranted = message();
        UUID fourth = ask(ungranted);
        grantEnded = true;
        assertThat(answer(fourth, personalAnswer()))
                .as("the personal grant ended")
                .isEqualTo(new CommitResult.Settled(MentorAttempt.EndReason.ANSWERED, MentorRequest.State.ANSWERED));
        assertThat(effect(answerKey(ungranted)))
                .as("the personal grant ended")
                .containsEntry("kind", "ANSWER")
                .containsEntry("outcome", null);
    }

    @Test
    void shouldKeepAnswersInTheSameThreadTogetherAndSeparateFromTheTopLevel() {
        String root = message();
        UUID top = ask(root);
        answer(top, personalAnswer());
        UUID first = ask(message(), root);
        answer(first, personalAnswer());
        UUID second = ask(message(), root);
        answer(second, personalAnswer());

        assertThat(owner.queryForList("""
                SELECT m.request_id FROM mentor_message m JOIN mentor_place p ON p.id = m.place_id
                 WHERE p.account_id = ? AND p.workspace_id = ? AND p.binding_id = ? AND p.container_id = ?
                   AND p.kind = 'SLACK_DM_THREAD' AND p.thread_root = ?
                """, UUID.class, account, workspace, binding, "D" + binding, root))
                .containsExactlyInAnyOrder(first, second);
        assertThat(owner.queryForList("SELECT kind FROM mentor_place WHERE account_id = ?", String.class, account))
                .containsExactlyInAnyOrder("SLACK_DM", "SLACK_DM_THREAD");
    }

    @Test
    void shouldRollBackTheAnswerTextWithItsEffectAndAddNothingWhenTheCommitIsReplayed() {
        String message = message();
        UUID request = ask(message);
        AttemptLease lease = held();

        new TransactionTemplate(transactions).executeWithoutResult(status -> {
            assertThat(attempts.commit(lease, personalAnswer()))
                    .isEqualTo(
                            new CommitResult.Settled(MentorAttempt.EndReason.ANSWERED, MentorRequest.State.ANSWERED));
            assertThat(effectRows.answerOf(account, request)).isPresent();
            status.setRollbackOnly();
        });

        assertThat(messages(request)).isEmpty();
        assertThat(owner.queryForList("SELECT id FROM mentor_place WHERE account_id = ?", UUID.class, account))
                .isEmpty();
        assertThat(effectCount(answerKey(message))).isZero();

        var answered = personalAnswer();
        commit(lease, answered);
        String key = answerKey(message);
        Object first = effect(key).get("id");
        var original = messages(request);
        assertThat(original).hasSize(1);
        var replay = new Outcome.Answered(answered.basis(), "Use an early return.");

        assertThat(commit(lease, replay)).isEqualTo(new CommitResult.Lost());
        new TransactionTemplate(transactions).executeWithoutResult(status -> {
            owners.ofJob(account);
            var row =
                    attemptRows.requestOf(account, OwnerKind.PERSONAL, request).orElseThrow();
            effects.settled(row, MentorRequest.State.ANSWERED, replay);
        });

        assertThat(messages(request)).isEqualTo(original);
        assertThat(owner.queryForObject(
                        "SELECT text FROM mentor_message WHERE account_id = ? AND request_id = ? AND kind = 'ANSWER'",
                        String.class,
                        account,
                        request))
                .isEqualTo(answered.text());
        assertThat(owner.queryForObject(
                        "SELECT count(*) FROM mentor_effect WHERE account_id = ? AND effect_key = ?",
                        Integer.class,
                        account,
                        key))
                .isEqualTo(1);
        assertThat(effect(key).get("id")).isEqualTo(first);
        assertThat(actionCount(key)).isEqualTo(1);
    }

    @Test
    void shouldWriteNoAnswerWhenTheBasisIsStaleTheAskerLostTheirAuthorityOrAStopSettledTheQuestion() {
        String message = message();
        UUID request = ask(message);
        when(evidence.isCurrentForAttempt(any(), any(), any(), any(), anyLong()))
                .thenReturn(false);

        assertThat(answer(request, personalAnswer()))
                .isEqualTo(new CommitResult.Settled(MentorAttempt.EndReason.BASIS_CHANGED, MentorRequest.State.FAILED));

        assertThat(messages(request)).isEmpty();
        assertThat(owner.queryForList("SELECT id FROM mentor_place WHERE account_id = ?", UUID.class, account))
                .isEmpty();
        assertThat(effectCount(answerKey(message))).isZero();
        assertThat(effect(failureKey(message)))
                .containsEntry("kind", "TERMINAL_FAILURE")
                .containsEntry("basis_id", null);

        when(evidence.isCurrentForAttempt(any(), any(), any(), any(), anyLong()))
                .thenReturn(true);
        String refused = message();
        UUID unauthorized = ask(refused);
        AttemptLease refusedLease = held();
        authorized = false;

        assertThat(commit(refusedLease, personalAnswer()))
                .as("the asker lost their authority")
                .isEqualTo(new CommitResult.Settled(
                        MentorAttempt.EndReason.AUTHORIZATION_CHANGED, MentorRequest.State.FAILED));
        assertThat(messages(unauthorized)).isEmpty();
        assertThat(effectCount(answerKey(refused))).isZero();
        assertThat(effectCount(failureKey(refused))).isZero();
        assertThat(actionCount(failureKey(refused))).isZero();
        assertThat(effect(receiptKey(refused)))
                .containsEntry("outcome", "REFUSED")
                .containsEntry("outcome_reason", "SUPPRESSED");

        authorized = true;
        String halted = message();
        UUID stopped = ask(halted);
        AttemptLease stoppedLease = held();
        admit(IngressKind.CONTROL_STOP, "s" + halted, halted);

        assertThat(commit(stoppedLease, personalAnswer()))
                .as("a Stop settled the question")
                .isEqualTo(new CommitResult.Settled(MentorAttempt.EndReason.FENCED, MentorRequest.State.STOPPED));
        assertThat(messages(stopped)).isEmpty();
        assertThat(actionCount(answerKey(halted))).isZero();
        assertThat(effectCount(answerKey(halted))).isZero();
        assertThat(effectCount(failureKey(halted))).isZero();
        assertThat(requestRow(stopped)).containsEntry("state", "STOPPED");
    }

    @Test
    void shouldWriteTheFixedFailureWhenAQuestionRanOutOfWorkTimeOrPrepareRefusesItsRoute() {
        String message = message();
        ask(message);
        AttemptLease lease = held();
        owner.update(
                "UPDATE mentor_attempt SET deadline = now() - interval '1 second' WHERE id = ?", lease.attemptId());
        String key = failureKey(message);
        busy = true;

        assertThatThrownBy(this::control)
                .as("a busy guard fails the pass for a retry, and is no refusal")
                .isInstanceOf(CannotAcquireLockException.class);
        assertThat(effectCount(key)).isZero();
        busy = false;

        assertThat(control()).isOne();
        assertThat(effect(key))
                .containsEntry("kind", "TERMINAL_FAILURE")
                .containsEntry("basis_id", null)
                .containsEntry("outcome", null);
        assertThat(action(key)).containsEntry("lane_key", "mentor-effect:" + binding + ":" + account);
        assertThat(actionCount(key)).isOne();
        assertThat(coverageCount(message)).as("a failure line covers nothing").isZero();

        String unroutable = message();
        ask(unroutable);
        AttemptLease unprepared = claim().getFirst();

        var prepared = new TransactionTemplate(transactions).execute(status -> attempts.prepare(unprepared));

        assertThat(prepared)
                .isInstanceOfSatisfying(
                        PrepareResult.Refused.class,
                        refused -> assertThat(refused.request()).isEqualTo(MentorRequest.State.FAILED));
        assertThat(effect(failureKey(unroutable)))
                .as("prepare refused the question's route")
                .containsEntry("kind", "TERMINAL_FAILURE")
                .containsEntry("basis_id", null);
        assertThat(actionCount(failureKey(unroutable))).isOne();
        assertThat(coverageCount(unroutable))
                .as("a failure line covers nothing")
                .isZero();
    }

    @Test
    void shouldWriteOneUnpromptedNoticeForADecisionAndNoneWithoutThePersonsSlackAuthorityOrOnARetry() {
        MentorAuthorization refusing = mock(MentorAuthorization.class);
        when(refusing.captureSlack(any(), any(), any())).thenReturn(new MentorAuthorization.Capture.Refused());
        MentorAuthorization busy = mock(MentorAuthorization.class);
        when(busy.captureSlack(any(), any(), any())).thenReturn(new MentorAuthorization.Capture.Busy());

        assertThat(unprompted(
                        new MentorEffects(
                                effectRows,
                                places,
                                actions,
                                revisions,
                                refusing,
                                coverage,
                                coverageRows,
                                meters,
                                clock),
                        "refused"))
                .isEmpty();
        assertThatThrownBy(() -> unprompted(
                        new MentorEffects(
                                effectRows, places, actions, revisions, busy, coverage, coverageRows, meters, clock),
                        "busy"))
                .as("a busy guard fails the transaction for a retry, and is no refusal")
                .isInstanceOf(CannotAcquireLockException.class);
        assertThat(owner.queryForObject(
                        "SELECT count(*) FROM mentor_effect WHERE account_id = ? AND kind = 'UNPROMPTED_NOTICE'",
                        Integer.class,
                        account))
                .isZero();

        Optional<UUID> written = unprompted(effects, "decision-1");
        Optional<UUID> retried = unprompted(effects, "decision-1");

        String key = unpromptedKey("decision-1");
        var notice = effect(key);
        assertThat(written).contains((UUID) Objects.requireNonNull(notice.get("id")));
        assertThat(retried).isEmpty();
        assertThat(notice)
                .containsEntry("kind", "UNPROMPTED_NOTICE")
                .containsEntry("request_id", null)
                .containsEntry("request_version", null)
                .containsEntry("delivery_generation", null)
                .containsEntry("audience_container_id", "U" + account)
                .containsEntry("route_channel_id", "U" + account)
                .containsEntry("route_outbound_parent", null)
                .containsEntry("route_native_asker_id", "U" + account)
                .containsEntry("scope_authority", "SLACK")
                .containsEntry("scope_binding_id", binding)
                .containsEntry("outcome", null);
        assertThat((String) notice.get("route_source_ts")).matches("\\d+\\.\\d{6}");
        assertThat(notice.get("created_at")).isNotNull();
        assertThat(action(key))
                .containsEntry("id", notice.get("action_id"))
                .containsEntry("kind", "MENTOR_EFFECT")
                .containsEntry("state", "ADMITTED")
                .containsEntry("lane_key", "mentor-effect:" + binding + ":" + account)
                .containsEntry(
                        "effect_id", Objects.requireNonNull(notice.get("id")).toString());
        assertThat(actionCount(key)).isOne();

        // A decision from before a restore was lifted waits for the check of what was already sent.
        new TransactionTemplate(transactions).executeWithoutResult(status -> {
            jdbc.update("""
                INSERT INTO restore_barrier (id, held_since, lifted_at, lift_counts)
                     VALUES (1, TIMESTAMPTZ '2026-01-02 00:00:00+00', TIMESTAMPTZ '2026-01-02 01:00:00+00', '{}')
                ON CONFLICT (id) DO UPDATE SET held_since = excluded.held_since,
                     lifted_at = excluded.lifted_at, lift_counts = excluded.lift_counts
                """);

            var decision = "restored-decision";
            assertThat(unprompted(effects, decision, Instant.parse("2026-01-01T00:00:00Z")))
                    .isPresent();
            assertThat(jdbc.queryForObject("""
                    SELECT restore_outcome FROM agent_action WHERE workspace_id = ? AND idempotency_key = ?
                    """, String.class, workspace, unpromptedKey(decision)))
                    .isEqualTo("PENDING");
            status.setRollbackOnly();
        });
    }

    @Test
    void shouldEndAQuestionThatAnotherPostAnswersWithoutAnAnswerAtTheCommitAndAtTheClaim() {
        String message = message();
        UUID request = ask(message);
        AttemptLease lease = held();
        String other = "slack:v1:" + "a".repeat(40);
        cover(message, request, other);
        double before = alreadyAnswered();

        assertThat(commit(lease, personalAnswer()))
                .isEqualTo(new CommitResult.Settled(
                        MentorAttempt.EndReason.ALREADY_ANSWERED, MentorRequest.State.ANSWERED));

        assertThat(messages(request)).isEmpty();
        assertThat(owner.queryForList("SELECT id FROM mentor_place WHERE account_id = ?", UUID.class, account))
                .isEmpty();
        assertThat(effectCount(answerKey(message))).isZero();
        assertThat(actionCount(answerKey(message))).isZero();
        assertThat(requestRow(request))
                .containsEntry("state", "ANSWERED")
                .containsEntry("end_reason", "ALREADY_ANSWERED");
        assertThat(attemptRow(lease.attemptId())).containsEntry("end_reason", "ALREADY_ANSWERED");
        assertThat(coverage(message)).containsEntry("delivery_key", other);
        assertThat(alreadyAnswered()).isGreaterThanOrEqualTo(before + 1);

        String unstarted = message();
        UUID never = ask(unstarted);
        cover(unstarted, never, "slack:v1:" + "b".repeat(40));

        assertThat(claim()).as("a covered question starts no attempt").isEmpty();

        assertThat(requestRow(never))
                .containsEntry("state", "ANSWERED")
                .containsEntry("end_reason", "ALREADY_ANSWERED");
        assertThat(owner.queryForList(
                        "SELECT state, end_reason, claims FROM mentor_attempt WHERE account_id = ? AND request_id = ?",
                        account,
                        never))
                .singleElement()
                .satisfies(attempt -> assertThat(attempt)
                        .containsEntry("state", "ENDED")
                        .containsEntry("end_reason", "ALREADY_ANSWERED")
                        .containsEntry("claims", 0));
        assertThat(effectCount(answerKey(unstarted))).isZero();
    }

    /** An attempt that another transition holds keeps the covered question live; the next claim ends it. */
    @Test
    void shouldLeaveAQuestionWithAHeldAttemptLiveAndEndItAtTheNextClaim() throws Exception {
        String message = message();
        UUID request = ask(message);
        cover(message, request, "slack:v1:" + "6".repeat(40));

        var administrator = PostgreSQLTestContainer.administrator();
        try (var holder = DriverManager.getConnection(
                administrator.jdbcUrl(), administrator.username(), administrator.password())) {
            holder.setAutoCommit(false);
            var hold = new JdbcTemplate(new SingleConnectionDataSource(holder, true));
            hold.execute("SET LOCAL search_path TO " + owner.queryForObject("SELECT current_schema()", String.class));
            hold.queryForList(
                    "SELECT id FROM mentor_attempt WHERE account_id = ? AND request_id = ? FOR UPDATE",
                    account,
                    request);

            var held = claim();

            assertThat(held).isEmpty();
            assertThat(requestRow(request)).containsEntry("state", "OPEN").containsEntry("end_reason", null);
            holder.rollback();
        }

        var leases = claim();

        assertThat(leases).isEmpty();
        assertThat(requestRow(request))
                .containsEntry("state", "ANSWERED")
                .containsEntry("end_reason", "ALREADY_ANSWERED");
        assertThat(effectCount(answerKey(message))).isZero();
    }

    /** What the sending unit does: the write fence, the owner bound and its row locked, then the notice. */
    private Optional<UUID> unprompted(MentorEffects writer, String decision) {
        return unprompted(writer, decision, Instant.now());
    }

    private Optional<UUID> unprompted(MentorEffects writer, String decision, Instant occurrence) {
        var notice = new MentorEffects.UnpromptedNotice(
                account,
                new Binding(workspace, binding, "T" + binding),
                "U" + account,
                decision,
                occurrence,
                Instant.now().plus(Duration.ofHours(1)));
        return Objects.requireNonNull(new TransactionTemplate(transactions).execute(status -> {
            assertThat(removals.holdForAccount(account, Removals.AccountWrite.CONTENT))
                    .isTrue();
            owners.ofJob(account);
            var _ = rows.insertOwner(account);
            var _ = rows.lockOwner(account);
            return writer.unprompted(notice);
        }));
    }

    private CommitResult answer(UUID request, Outcome outcome) {
        AttemptLease lease = held();
        assertThat(lease.requestId()).isEqualTo(request);
        return commit(lease, outcome);
    }

    /**
     * One claim. A claim passes over an owner row that another writer holds, as a sweep over all people does, so this one
     * first waits for the row: what it then leases or refuses is the rule's answer.
     */
    private List<AttemptLease> claim() {
        return Objects.requireNonNull(new TransactionTemplate(transactions).execute(status -> {
            assertThat(removals.holdForAccount(account, Removals.AccountWrite.CONTENT))
                    .isTrue();
            owners.ofJob(account);
            assertThat(attemptRows.lockOwner(account)).isPresent();
            return attempts.claim(account, WorkClass.INTERACTIVE, 1, LEASE);
        }));
    }

    private AttemptLease held() {
        var leases = claim();
        assertThat(leases).hasSize(1);
        AttemptLease lease = leases.getFirst();
        owner.update("""
                UPDATE mentor_attempt SET route_payer = 'WORKSPACE', route_model_catalog = 'WORKSPACE', route_workspace_id = ?, route_model_id = 7,
                    route_connection_id = 9 WHERE id = ?
                """, workspace, lease.attemptId());
        owner.update("""
                UPDATE mentor_attempt SET observed_epoch = ?, observed_at = clock_timestamp(), observed_reader_epoch = 5,
                    observed_readers = ARRAY['U' || account_id] WHERE id = ?
                """, lease.leaseEpoch(), lease.attemptId());
        return lease;
    }

    private static Outcome.Answered personalAnswer() {
        return new Outcome.Answered(new BasisRef(UUID.randomUUID()), "Use a guard clause.");
    }

    private CommitResult commit(AttemptLease lease, Outcome outcome) {
        return Objects.requireNonNull(
                new TransactionTemplate(transactions).execute(status -> attempts.commit(lease, outcome)));
    }

    private List<@Nullable UUID> messages(UUID request) {
        return owner.queryForList(
                "SELECT id FROM mentor_message WHERE account_id = ? AND request_id = ?", UUID.class, account, request);
    }

    private UUID ask(String message) {
        return ask(message, null);
    }

    private UUID ask(String message, @Nullable String root) {
        var admission = admit(IngressKind.MESSAGE, "e" + message, message, root);
        return Objects.requireNonNull(((Admission.Admitted) admission).request())
                .requestId();
    }

    private Admission admit(IngressKind kind, String event, String message) {
        return admit(kind, event, message, null);
    }

    private Admission admit(IngressKind kind, String event, String message, @Nullable String root) {
        Instant now = Instant.now();
        var envelope = new IngressEnvelope(
                kind,
                new ProviderEventKey(binding, event),
                new VerifiedActor("U" + account, account),
                new Binding(workspace, binding, "T" + binding),
                new Audience(Transport.SLACK, binding, "D" + binding, root),
                new MessageRef(message, "1700000000.000100"),
                "provider-event:1",
                now,
                now);
        return Objects.requireNonNull(
                new TransactionTemplate(transactions).execute(status -> intake.admit(envelope, Producer.MENTOR)));
    }

    private Route route(String message) {
        return new Route(
                Transport.SLACK,
                "T" + binding,
                "D" + binding,
                null,
                message,
                workspace,
                binding,
                account,
                "U" + account);
    }

    private String source(String message) {
        return MentorEffectKeys.sourceKey(route(message));
    }

    private String receiptKey(String message) {
        return MentorEffectKeys.receiptKey(route(message));
    }

    private String answerKey(String message) {
        return MentorEffectKeys.terminalKey(EffectKind.ANSWER, route(message));
    }

    private String failureKey(String message) {
        return MentorEffectKeys.terminalKey(EffectKind.TERMINAL_FAILURE, route(message));
    }

    private String noticeKey() {
        return MentorEffectKeys.noticeKey(account, new Binding(workspace, binding, "T" + binding), "D" + binding);
    }

    private String unpromptedKey(String decision) {
        Instant now = Instant.now();
        return MentorEffectKeys.unpromptedKey(new MentorEffects.UnpromptedNotice(
                account, new Binding(workspace, binding, "T" + binding), "U" + account, decision, now, now));
    }

    /** A coverage row for the question's source, as another answer's commit would write it. */
    private void cover(String message, UUID request, String key) {
        owner.update("""
                INSERT INTO reply_coverage (workspace_id, source_key, account_id, request_id, delivery_key)
                VALUES (?, ?, ?, ?, ?)
                """, workspace, source(message), account, request, key);
    }

    private Map<String, @Nullable Object> coverage(String message) {
        return owner.queryForMap(
                "SELECT * FROM reply_coverage WHERE workspace_id = ? AND source_key = ?", workspace, source(message));
    }

    private int coverageCount(String message) {
        return Objects.requireNonNull(owner.queryForObject(
                "SELECT count(*) FROM reply_coverage WHERE workspace_id = ? AND source_key = ?",
                Integer.class,
                workspace,
                source(message)));
    }

    private Map<String, @Nullable Object> requestRow(UUID request) {
        return owner.queryForMap(
                "SELECT state, end_reason FROM mentor_request WHERE account_id = ? AND id = ?", account, request);
    }

    private Map<String, @Nullable Object> attemptRow(UUID attempt) {
        return owner.queryForMap(
                "SELECT state, end_reason FROM mentor_attempt WHERE account_id = ? AND id = ?", account, attempt);
    }

    private double alreadyAnswered() {
        return meters.counter(MentorMetrics.ALREADY_ANSWERED).count();
    }

    private Map<String, @Nullable Object> effect(String key) {
        return owner.queryForMap(
                "SELECT * FROM mentor_effect WHERE account_id = ? AND owner_kind = 'PERSONAL' AND effect_key = ?",
                account,
                key);
    }

    private Map<String, @Nullable Object> action(String key) {
        return owner.queryForMap("""
                SELECT id, kind, state, lane_key, next_attempt_at, payload ->> 'effectId' AS effect_id
                  FROM agent_action WHERE workspace_id = ? AND idempotency_key = ?
                """, workspace, key);
    }

    /** Ends the notice's action and records the outcome that the outbox's settlement would. */
    private void endNotice(String key, String outcome) {
        endNoticeAction(key);
        owner.update("""
                UPDATE mentor_effect SET outcome = ?, settled_at = clock_timestamp(),
                       outcome_reason = CASE WHEN ? = 'REFUSED' THEN 'NOTICE_FAILED' END,
                       outcome_provider_ref = CASE WHEN ? = 'DELIVERED' THEN '1700000000.000200' END
                 WHERE account_id = ? AND effect_key = ?
                """, outcome, outcome, outcome, account, key);
    }

    private void endNoticeAction(String key) {
        owner.update("""
                UPDATE agent_action SET state = 'CANCELLED', stop_reason = 'WITHDRAWN', payload = NULL,
                       ended_at = clock_timestamp(), updated_at = clock_timestamp()
                 WHERE workspace_id = ? AND idempotency_key = ?
                """, workspace, key);
    }

    private int control() {
        return Objects.requireNonNull(new TransactionTemplate(transactions)
                .execute(status -> attempts.control(account, MentorRequest.Kind.MESSAGE, 10)));
    }

    private int effectCount(String key) {
        return Objects.requireNonNull(owner.queryForObject(
                "SELECT count(*) FROM mentor_effect WHERE account_id = ? AND effect_key = ?",
                Integer.class,
                account,
                key));
    }

    private int actionCount(String key) {
        return Objects.requireNonNull(owner.queryForObject(
                "SELECT count(*) FROM agent_action WHERE workspace_id = ? AND idempotency_key = ?",
                Integer.class,
                workspace,
                key));
    }

    private static String message() {
        var random = ThreadLocalRandom.current();
        return random.nextLong(1_000_000_000L, 9_999_999_999L) + "." + random.nextInt(100_000, 999_999);
    }

    /** The write fence admits an account with a linked identity only. */
    private long linkedAccount() {
        Account saved = accounts.saveAndFlush(new Account("Mentor asker"));
        IdentityProvider slack =
                IdentityProviderFixtures.provider(providers, IdentityProviderType.SLACK, "https://slack.com");
        Identity identity = new Identity();
        identity.setAccount(saved);
        identity.setProviderId(Objects.requireNonNull(slack.getId()));
        identity.setProviderUserKey("mentor-asker-" + saved.getId());
        identities.saveAndFlush(identity);
        return Objects.requireNonNull(saved.getId());
    }
}

package de.tum.cit.aet.hephaestus.mentor.runtime;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatIllegalArgumentException;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import de.tum.cit.aet.hephaestus.core.action.AgentActions;
import de.tum.cit.aet.hephaestus.core.action.DeliveryKeys;
import de.tum.cit.aet.hephaestus.core.auth.domain.Account;
import de.tum.cit.aet.hephaestus.core.auth.domain.AccountRepository;
import de.tum.cit.aet.hephaestus.core.auth.domain.Identity;
import de.tum.cit.aet.hephaestus.core.auth.domain.IdentityRepository;
import de.tum.cit.aet.hephaestus.core.privacy.spi.OwnerScope;
import de.tum.cit.aet.hephaestus.core.privacy.spi.PersonDataCopyFence;
import de.tum.cit.aet.hephaestus.core.privacy.spi.PersonDataWriteFence;
import de.tum.cit.aet.hephaestus.core.security.SystemSecrets;
import de.tum.cit.aet.hephaestus.integration.core.connection.IdentityProvider;
import de.tum.cit.aet.hephaestus.integration.core.connection.IdentityProviderRepository;
import de.tum.cit.aet.hephaestus.integration.core.connection.IdentityProviderType;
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
import de.tum.cit.aet.hephaestus.mentor.spi.PersonalModelAdmission;
import de.tum.cit.aet.hephaestus.mentor.spi.Producer;
import de.tum.cit.aet.hephaestus.mentor.spi.ProviderEventKey;
import de.tum.cit.aet.hephaestus.mentor.spi.ReplyCoverage;
import de.tum.cit.aet.hephaestus.mentor.spi.ReplyCoverageRestore.Covered;
import de.tum.cit.aet.hephaestus.mentor.spi.ReplyCoverageRestore.Restored;
import de.tum.cit.aet.hephaestus.mentor.spi.Route;
import de.tum.cit.aet.hephaestus.mentor.spi.ScopeStamp;
import de.tum.cit.aet.hephaestus.mentor.spi.Transport;
import de.tum.cit.aet.hephaestus.mentor.spi.VerifiedActor;
import de.tum.cit.aet.hephaestus.testconfig.BaseIntegrationTest;
import de.tum.cit.aet.hephaestus.testconfig.PostgreSQLTestContainer;
import de.tum.cit.aet.hephaestus.testconfig.WorkspaceTestFixtures;
import de.tum.cit.aet.hephaestus.workspace.WorkspaceRepository;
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
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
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
 * and a source that another post answers gets no second answer: not at the commit, not at the claim, and not after a
 * restore rebuilt its coverage.
 */
class MentorEffectIntentsIntegrationTest extends BaseIntegrationTest {
    private static final Duration LEASE = Duration.ofMinutes(2);

    @Autowired
    private MentorSourceRepository rows;

    @Autowired
    private MentorAttemptRepository attemptRows;

    @Autowired
    private MentorReviewSignals signals;

    @Autowired
    private MentorSourceEvidence sourceEvidence;

    @Autowired
    private MentorEffectRepository effectRows;

    @Autowired
    private AgentActions actions;

    @Autowired
    private SystemSecrets secrets;

    @Autowired
    private Clock clock;

    @Autowired
    private PersonDataCopyFence copies;

    @Autowired
    private PersonDataWriteFence fence;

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
    private ReplyCoverageRestorer restorer;
    /** The writer, with the same authorization port as intake and the commit. */
    private MentorEffects effects;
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
        MentorEvidenceBasis basis = mock(MentorEvidenceBasis.class);
        when(basis.isCurrentForAttempt(any(), any(), any(), any(), anyLong())).thenReturn(true);
        effects = new MentorEffects(effectRows, actions, secrets, authorization, coverage, coverageRows, meters, clock);
        // No personal admission is wired, so a prepare refuses the route and the question gets its fixed failure.
        var rules = new MessageKindRules(
                authorization,
                new StaticListableBeanFactory(Map.of("basis", basis)).getBeanProvider(MentorEvidenceBasis.class),
                new StaticListableBeanFactory().getBeanProvider(PersonalModelAdmission.class),
                mock(PersonalTurnCommitments.class),
                effects);
        intake = new MentorIntake(
                rows, fence, owners, authorization, effects, mock(MentorTeamAttempts.class), Clock.systemUTC());
        attempts = new MentorAttempts(
                attemptRows, copies, fence, owners, authorization, sourceEvidence, List.of(rules), signals);
        restorer = new ReplyCoverageRestorer(owners, attempts, effects, coverage, coverageRows);
    }

    @Test
    void shouldWriteTheNoticeAndASuppressedReceiptForAPersonsFirstQuestionOnABinding() {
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
    }

    @Test
    void shouldWriteADelayedReceiptAndNoSecondNoticeForALaterQuestion() {
        ask(message());
        String message = message();
        ask(message);

        String key = receiptKey(message);
        var receipt = effect(key);
        assertThat(receipt).containsEntry("kind", "RECEIPT").containsEntry("outcome", null);
        var action = action(key);
        assertThat(action).containsEntry("id", receipt.get("action_id")).containsEntry("state", "ADMITTED");
        assertThat(((Timestamp) Objects.requireNonNull(action.get("next_attempt_at"))).toInstant())
                .isAfter(Instant.now().plus(MentorEffects.RECEIPT_DELAY).minusSeconds(5));
        assertThat(owner.queryForObject(
                        "SELECT count(*) FROM mentor_effect WHERE account_id = ? AND kind = 'RETENTION_NOTICE'",
                        Integer.class,
                        account))
                .isEqualTo(1);
    }

    @Test
    void shouldWriteANewNoticeWhenAnErasureDeletedTheOldOneAndItsActionEnded() {
        ask(message());
        String key = noticeKey();
        Object erased = effect(key).get("id");
        owner.update("""
                UPDATE agent_action SET state = 'CANCELLED', stop_reason = 'WITHDRAWN', payload = NULL,
                       ended_at = clock_timestamp(), updated_at = clock_timestamp()
                 WHERE workspace_id = ? AND idempotency_key = ?
                """, workspace, key);
        owner.update("DELETE FROM mentor_effect WHERE account_id = ? AND effect_key = ?", account, key);

        ask(message());

        var notice = effect(key);
        assertThat(notice.get("id")).isNotEqualTo(erased);
        assertThat(action(key))
                .containsEntry("id", notice.get("action_id"))
                .containsEntry("state", "ADMITTED")
                .containsEntry(
                        "effect_id", Objects.requireNonNull(notice.get("id")).toString());
    }

    @ParameterizedTest
    @ValueSource(strings = {"REFUSED", "EXPIRED", "UNCONFIRMED"})
    void shouldWriteANewNoticeWhenTheOldOneEndedUndelivered(String outcome) {
        ask(message());
        String key = noticeKey();
        Object ended = effect(key).get("id");
        endNotice(key, outcome);

        String message = message();
        ask(message);

        var notice = effect(key);
        assertThat(notice.get("id")).isNotEqualTo(ended);
        assertThat(notice).containsEntry("outcome", null);
        assertThat(action(key))
                .containsEntry("id", notice.get("action_id"))
                .containsEntry("state", "ADMITTED")
                .containsEntry(
                        "effect_id", Objects.requireNonNull(notice.get("id")).toString());
        assertThat(effect(receiptKey(message)))
                .as("the new notice is the question's receipt")
                .containsEntry("outcome", "REFUSED")
                .containsEntry("outcome_reason", "SUPPRESSED")
                .containsEntry("action_id", null);
    }

    @Test
    void shouldKeepADeliveredNoticeAndWriteADelayedReceipt() {
        ask(message());
        String key = noticeKey();
        Object delivered = effect(key).get("id");
        endNotice(key, "DELIVERED");

        String message = message();
        ask(message);

        assertThat(effect(key)).containsEntry("id", delivered).containsEntry("outcome", "DELIVERED");
        assertThat(effect(receiptKey(message))).containsEntry("outcome", null);
        assertThat(actionCount(receiptKey(message))).isOne();
    }

    @Test
    void shouldDeriveEachMarkerFromItsKeyUnderTheInstanceKey() {
        String message = message();
        ask(message);

        String key = receiptKey(message);
        assertThat(effect(key).get("marker")).isEqualTo(secrets.mac(MentorEffects.MARKER_PURPOSE, key));
        assertThat(secrets.mac(MentorEffects.MARKER_PURPOSE, key)).hasSize(64);
    }

    @Test
    void shouldWriteOneTerminalEffectAndOneActionKeyedByTheEffectKeyWhenAnAnswerCommits() {
        String message = message();
        UUID request = ask(message);
        var basis = new BasisRef(UUID.randomUUID());

        assertThat(answer(request, new Outcome.Answered(basis)))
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
    }

    @Test
    void shouldSuppressAnUnsentReceiptWhenTheAnswerCommits() {
        answer(ask(message()), new Outcome.Answered(new BasisRef(UUID.randomUUID())));
        String message = message();
        UUID request = ask(message);

        answer(request, new Outcome.Answered(new BasisRef(UUID.randomUUID())));

        assertThat(effect(receiptKey(message)))
                .containsEntry("outcome", "REFUSED")
                .containsEntry("outcome_reason", "SUPPRESSED");
    }

    @Test
    void shouldLeaveAReceiptWhoseActionAlreadyRanWhenTheAnswerCommits() {
        answer(ask(message()), new Outcome.Answered(new BasisRef(UUID.randomUUID())));
        String message = message();
        UUID request = ask(message);
        String key = receiptKey(message);
        owner.update("UPDATE agent_action SET attempts = 1 WHERE idempotency_key = ?", key);

        answer(request, new Outcome.Answered(new BasisRef(UUID.randomUUID())));

        assertThat(effect(key)).containsEntry("outcome", null);
        assertThat(effect(answerKey(message))).containsEntry("kind", "ANSWER");
    }

    @Test
    void shouldAddNothingWhenTheCommitIsReplayed() {
        String message = message();
        UUID request = ask(message);
        AttemptLease lease = held();
        var answered = new Outcome.Answered(new BasisRef(UUID.randomUUID()));
        commit(lease, answered);
        String key = answerKey(message);
        Object first = effect(key).get("id");

        assertThat(commit(lease, answered)).isEqualTo(new CommitResult.Lost());
        new TransactionTemplate(transactions).executeWithoutResult(status -> {
            owners.ofJob(account);
            var row =
                    attemptRows.requestOf(account, OwnerKind.PERSONAL, request).orElseThrow();
            effects.settled(row, MentorRequest.State.ANSWERED, null);
        });

        assertThat(owner.queryForObject(
                        "SELECT count(*) FROM mentor_effect WHERE account_id = ? AND effect_key = ?",
                        Integer.class,
                        account,
                        key))
                .isEqualTo(1);
        assertThat(effect(key).get("id")).isEqualTo(first);
        assertThat(actionCount(key)).isEqualTo(1);
    }

    /** An ended personal grant is no refusal: the answer from the default list commits, and its effect is written. */
    @Test
    void shouldCommitTheAnswerAndWriteItsTerminalEffectWhenThePersonalGrantEnded() {
        String message = message();
        UUID request = ask(message);
        grantEnded = true;

        assertThat(answer(request, new Outcome.Answered(new BasisRef(UUID.randomUUID()))))
                .isEqualTo(new CommitResult.Settled(MentorAttempt.EndReason.ANSWERED, MentorRequest.State.ANSWERED));
        assertThat(effect(answerKey(message))).containsEntry("kind", "ANSWER").containsEntry("outcome", null);
    }

    @Test
    void shouldWriteNoTerminalEffectWhenAStopSettlesTheQuestion() {
        String message = message();
        UUID request = ask(message);
        AttemptLease lease = held();
        admit(IngressKind.CONTROL_STOP, "s" + message, message);

        assertThat(commit(lease, new Outcome.Answered(new BasisRef(UUID.randomUUID()))))
                .isEqualTo(new CommitResult.Settled(MentorAttempt.EndReason.FENCED, MentorRequest.State.STOPPED));
        assertThat(actionCount(answerKey(message))).isZero();
        assertThat(effectCount(answerKey(message))).isZero();
        assertThat(effectCount(failureKey(message))).isZero();
        assertThat(requestRow(request)).containsEntry("state", "STOPPED");
    }

    @Test
    void shouldWriteNoTerminalEffectButSuppressTheReceiptWhenTheAskerLostTheirAuthority() {
        answer(ask(message()), new Outcome.Answered(new BasisRef(UUID.randomUUID())));
        String message = message();
        ask(message);
        AttemptLease lease = held();
        authorized = false;

        assertThat(commit(lease, new Outcome.Answered(new BasisRef(UUID.randomUUID()))))
                .isEqualTo(new CommitResult.Settled(
                        MentorAttempt.EndReason.AUTHORIZATION_CHANGED, MentorRequest.State.FAILED));
        assertThat(effectCount(failureKey(message))).isZero();
        assertThat(actionCount(failureKey(message))).isZero();
        assertThat(effect(receiptKey(message)))
                .containsEntry("outcome", "REFUSED")
                .containsEntry("outcome_reason", "SUPPRESSED");
    }

    @Test
    void shouldWriteTheFixedFailureWhenTheControlPassEndsAQuestionThatRanOutOfWorkTime() {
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
    }

    @Test
    void shouldWriteTheFixedFailureWhenPrepareRefusesTheQuestionsRoute() {
        String message = message();
        ask(message);
        var leases = Objects.requireNonNull(new TransactionTemplate(transactions)
                .execute(status -> attempts.claim(account, WorkClass.INTERACTIVE, 1, LEASE)));
        AttemptLease lease = leases.getFirst();

        var prepared = new TransactionTemplate(transactions).execute(status -> attempts.prepare(lease));

        assertThat(prepared)
                .isInstanceOfSatisfying(
                        PrepareResult.Refused.class,
                        refused -> assertThat(refused.request()).isEqualTo(MentorRequest.State.FAILED));
        assertThat(effect(failureKey(message)))
                .containsEntry("kind", "TERMINAL_FAILURE")
                .containsEntry("basis_id", null);
        assertThat(actionCount(failureKey(message))).isOne();
        assertThat(coverageCount(message)).as("a failure line covers nothing").isZero();
    }

    /** Claims the question's attempt, freezes its route and binds an observation, then commits {@code outcome}. */
    @Test
    void shouldWriteOneUnpromptedNoticeAndItsActionForADecisionAndNothingOnItsRetry() {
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
    }

    @Test
    void shouldWriteNoUnpromptedNoticeWithoutThePersonsSlackAuthority() {
        MentorAuthorization refusing = mock(MentorAuthorization.class);
        when(refusing.captureSlack(any(), any(), any())).thenReturn(new MentorAuthorization.Capture.Refused());
        MentorAuthorization busy = mock(MentorAuthorization.class);
        when(busy.captureSlack(any(), any(), any())).thenReturn(new MentorAuthorization.Capture.Busy());

        assertThat(unprompted(
                        new MentorEffects(
                                effectRows, actions, secrets, refusing, coverage, coverageRows, meters, clock),
                        "refused"))
                .isEmpty();
        assertThatThrownBy(() -> unprompted(
                        new MentorEffects(effectRows, actions, secrets, busy, coverage, coverageRows, meters, clock),
                        "busy"))
                .as("a busy guard fails the transaction for a retry, and is no refusal")
                .isInstanceOf(CannotAcquireLockException.class);
        assertThat(owner.queryForObject(
                        "SELECT count(*) FROM mentor_effect WHERE account_id = ? AND kind = 'UNPROMPTED_NOTICE'",
                        Integer.class,
                        account))
                .isZero();
    }

    @Test
    void shouldCheckAnUnpromptedNoticeWhenItsDecisionPredatesTheLift() {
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
    void shouldRefuseAnUnpromptedNoticeKeyThatDoesNotFitTheEffectKey() {
        var where = new Binding(workspace, binding, "T" + binding);
        Instant occurrence = Instant.now();
        Instant deadline = occurrence.plusSeconds(60);

        assertThatIllegalArgumentException()
                .isThrownBy(() -> new MentorEffects.UnpromptedNotice(account, where, "U1", "", occurrence, deadline));
        assertThatIllegalArgumentException()
                .isThrownBy(() -> new MentorEffects.UnpromptedNotice(
                        account, where, "U1", "k".repeat(MentorEffects.MAX_UNPROMPTED_KEY + 1), occurrence, deadline));
        assertThat(MentorEffects.slackTs(Instant.parse("2026-12-02T12:00:00.000042Z")))
                .isEqualTo("1796212800.000042");
    }

    @Test
    void shouldDeriveEachSlackKeyFromTheQuestionsSourceKey() {
        String message = message();
        String source = "slack:T" + binding + ":D" + binding + ":" + message;

        assertThat(receiptKey(message))
                .isEqualTo(DeliveryKeys.key(
                        DeliveryKeys.Kind.SLACK, workspace, "T" + binding, "D" + binding, "RECEIPT", source));
        assertThat(answerKey(message))
                .isEqualTo(DeliveryKeys.key(DeliveryKeys.Kind.SLACK, workspace, "T" + binding, "D" + binding, source));
        assertThat(failureKey(message))
                .isEqualTo(DeliveryKeys.key(
                        DeliveryKeys.Kind.SLACK, workspace, "T" + binding, "D" + binding, "FAILURE", source));
        assertThat(MentorEffectKeys.terminalKey(EffectKind.CONTINUATION, route(message)))
                .isEqualTo(DeliveryKeys.key(
                        DeliveryKeys.Kind.SLACK, workspace, "T" + binding, "D" + binding, "CONTINUATION", source, "0"));
        assertThat(noticeKey())
                .isEqualTo(DeliveryKeys.key(
                        DeliveryKeys.Kind.NOTIFY, workspace, "retention:" + account + ":" + binding, "D" + binding));
        assertThat(unpromptedKey("decision-1"))
                .isEqualTo(DeliveryKeys.key(
                        DeliveryKeys.Kind.NOTIFY,
                        workspace,
                        "unprompted:" + account + ":decision-1",
                        "dm-user:T" + binding + ":U" + account));
    }

    @Test
    void shouldRecordTheEffectKeyAsTheActionsDeliveryKey() {
        // The first question's receipt is the notice, so it has no action; the second one's receipt has.
        ask(message());
        String message = message();
        ask(message);

        String key = receiptKey(message);
        assertThat(owner.queryForObject(
                        "SELECT delivery_key FROM agent_action WHERE workspace_id = ? AND idempotency_key = ?",
                        String.class,
                        workspace,
                        key))
                .isEqualTo(key)
                .startsWith("slack:v1:");
    }

    @Test
    void shouldCoverTheSourceWithTheAnswersKeyWhenTheAnswerCommits() {
        String message = message();
        UUID request = ask(message);

        answer(request, new Outcome.Answered(new BasisRef(UUID.randomUUID())));

        assertThat(coverage(message))
                .containsEntry("delivery_key", answerKey(message))
                .containsEntry("request_id", request)
                .containsEntry("account_id", account)
                .containsEntry("post_ts", null);
    }

    @Test
    void shouldEndTheQuestionAlreadyAnsweredWithNoAnswerWhenAnotherPostCoversItsSource() {
        String message = message();
        UUID request = ask(message);
        AttemptLease lease = held();
        String other = "slack:v1:" + "a".repeat(40);
        cover(message, request, other, null);
        double before = alreadyAnswered("answer");

        assertThat(commit(lease, new Outcome.Answered(new BasisRef(UUID.randomUUID()))))
                .isEqualTo(new CommitResult.Settled(
                        MentorAttempt.EndReason.ALREADY_ANSWERED, MentorRequest.State.ANSWERED));

        assertThat(effectCount(answerKey(message))).isZero();
        assertThat(actionCount(answerKey(message))).isZero();
        assertThat(requestRow(request))
                .containsEntry("state", "ANSWERED")
                .containsEntry("end_reason", "ALREADY_ANSWERED");
        assertThat(attemptRow(lease.attemptId())).containsEntry("end_reason", "ALREADY_ANSWERED");
        assertThat(coverage(message)).containsEntry("delivery_key", other);
        assertThat(alreadyAnswered("answer")).isGreaterThanOrEqualTo(before + 1);
    }

    @Test
    void shouldStartNoAttemptForAQuestionThatAnotherPostAnswers() {
        String message = message();
        UUID request = ask(message);
        cover(message, request, "slack:v1:" + "b".repeat(40), null);

        var leases = Objects.requireNonNull(new TransactionTemplate(transactions)
                .execute(status -> attempts.claim(account, WorkClass.INTERACTIVE, 1, LEASE)));

        assertThat(leases).isEmpty();
        assertThat(requestRow(request))
                .containsEntry("state", "ANSWERED")
                .containsEntry("end_reason", "ALREADY_ANSWERED");
        assertThat(owner.queryForList(
                        "SELECT state, end_reason, claims FROM mentor_attempt WHERE account_id = ? AND request_id = ?",
                        account,
                        request))
                .singleElement()
                .satisfies(attempt -> assertThat(attempt)
                        .containsEntry("state", "ENDED")
                        .containsEntry("end_reason", "ALREADY_ANSWERED")
                        .containsEntry("claims", 0));
        assertThat(effectCount(answerKey(message))).isZero();
    }

    @Test
    void shouldRestoreTheCoverageOfAnOpenQuestionAndEndItAlreadyAnswered() {
        String message = message();
        UUID request = ask(message);
        String found = "slack:v1:" + "c".repeat(40);
        double before = alreadyAnswered("restore");

        assertThat(restore(new Covered(source(message), found, "1700000001.000100")))
                .containsExactly(Map.entry(source(message), Restored.RESTORED));

        assertThat(coverage(message))
                .containsEntry("delivery_key", found)
                .containsEntry("request_id", request)
                .containsEntry("post_ts", "1700000001.000100");
        assertThat(requestRow(request))
                .containsEntry("state", "ANSWERED")
                .containsEntry("end_reason", "ALREADY_ANSWERED");
        assertThat(owner.queryForObject(
                        "SELECT end_reason FROM mentor_attempt WHERE account_id = ? AND request_id = ?",
                        String.class,
                        account,
                        request))
                .isEqualTo("ALREADY_ANSWERED");
        assertThat(alreadyAnswered("restore")).isGreaterThanOrEqualTo(before + 1);
    }

    @Test
    void shouldWithdrawAnUnsentAnswerWithAnotherKeyWhenARestoreFindsTheAnsweringPost() {
        String message = message();
        UUID request = ask(message);
        answer(request, new Outcome.Answered(new BasisRef(UUID.randomUUID())));
        String found = "slack:v1:" + "d".repeat(40);

        assertThat(restore(new Covered(source(message), found, "1700000001.000200")))
                .containsExactly(Map.entry(source(message), Restored.RESTORED));

        assertThat(effect(answerKey(message)))
                .as("the withdrawal ends the answer at once")
                .containsEntry("outcome", "REFUSED")
                .containsEntry("outcome_reason", "ALREADY_ANSWERED");
        assertThat(action(answerKey(message)))
                .as("the restore locks no other outbox action")
                .containsEntry("state", "ADMITTED");
        assertThat(coverage(message))
                .containsEntry("delivery_key", found)
                .containsEntry("post_ts", "1700000001.000200");
        assertThat(requestRow(request))
                .containsEntry("state", "ANSWERED")
                .containsEntry("end_reason", "ALREADY_ANSWERED");
    }

    @Test
    void shouldKeepBothAnswersAsADuplicateWhenTheOtherAnswersWriteMayHaveBegun() {
        String message = message();
        UUID request = ask(message);
        answer(request, new Outcome.Answered(new BasisRef(UUID.randomUUID())));
        owner.update("UPDATE agent_action SET attempts = 1 WHERE idempotency_key = ?", answerKey(message));

        assertThat(restore(new Covered(source(message), "slack:v1:" + "e".repeat(40), "1700000001.000300")))
                .containsExactly(Map.entry(source(message), Restored.DUPLICATE));

        assertThat(effect(answerKey(message))).containsEntry("outcome", null);
        assertThat(coverage(message))
                .containsEntry("delivery_key", answerKey(message))
                .containsEntry("post_ts", null);
        assertThat(requestRow(request)).containsEntry("end_reason", null);
    }

    @Test
    void shouldKeepBothAnswersAsADuplicateWhenAnotherKeysPostIsRecorded() {
        String message = message();
        UUID request = ask(message);
        String posted = "slack:v1:" + "f".repeat(40);
        cover(message, request, posted, "1700000001.000400");

        assertThat(restore(new Covered(source(message), "slack:v1:" + "0".repeat(40), "1700000001.000500")))
                .containsExactly(Map.entry(source(message), Restored.DUPLICATE));

        assertThat(coverage(message))
                .containsEntry("delivery_key", posted)
                .containsEntry("post_ts", "1700000001.000400");
    }

    @Test
    void shouldSkipASourceThatIsGoneWhenARestoreFindsItsPost() {
        String deleted = message();
        UUID request = ask(deleted);
        admit(IngressKind.MESSAGE_DELETED, "d" + deleted, deleted);
        String unknown = message();

        assertThat(restore(
                        new Covered(source(deleted), "slack:v1:" + "1".repeat(40), "1700000001.000600"),
                        new Covered(source(unknown), "slack:v1:" + "2".repeat(40), "1700000001.000700")))
                .containsExactlyInAnyOrderEntriesOf(
                        Map.of(source(deleted), Restored.GONE, source(unknown), Restored.GONE));

        assertThat(coverageCount(deleted)).isZero();
        assertThat(coverageCount(unknown)).isZero();
        assertThat(requestRow(request).get("end_reason")).isNotEqualTo("ALREADY_ANSWERED");
    }

    @Test
    void shouldSkipAnotherAccountsQuestionAndChangeNoneOfItsRows() {
        String message = message();
        UUID request = ask(message);
        answer(request, new Outcome.Answered(new BasisRef(UUID.randomUUID())));
        long stranger = linkedAccount();

        assertThat(restore(stranger, new Covered(source(message), "slack:v1:" + "5".repeat(40), "1700000001.001100")))
                .containsExactly(Map.entry(source(message), Restored.GONE));

        assertThat(effect(answerKey(message))).containsEntry("outcome", null);
        assertThat(coverage(message))
                .containsEntry("delivery_key", answerKey(message))
                .containsEntry("account_id", account)
                .containsEntry("post_ts", null);
        assertThat(requestRow(request)).containsEntry("state", "ANSWERED").containsEntry("end_reason", null);
    }

    @Test
    void shouldLeaveAQuestionWithAHeldAttemptLiveAndEndItAtTheNextClaim() throws Exception {
        String message = message();
        UUID request = ask(message);
        String found = "slack:v1:" + "6".repeat(40);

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

            assertThat(restore(new Covered(source(message), found, "1700000001.001200")))
                    .containsExactly(Map.entry(source(message), Restored.RESTORED));
            holder.rollback();
        }
        assertThat(coverage(message)).containsEntry("delivery_key", found);
        assertThat(requestRow(request)).containsEntry("state", "OPEN").containsEntry("end_reason", null);

        var leases = Objects.requireNonNull(new TransactionTemplate(transactions)
                .execute(status -> attempts.claim(account, WorkClass.INTERACTIVE, 1, LEASE)));

        assertThat(leases).isEmpty();
        assertThat(requestRow(request))
                .containsEntry("state", "ANSWERED")
                .containsEntry("end_reason", "ALREADY_ANSWERED");
        assertThat(owner.queryForList(
                        "SELECT state, end_reason, claims FROM mentor_attempt WHERE account_id = ? AND request_id = ?",
                        account,
                        request))
                .singleElement()
                .satisfies(attempt -> assertThat(attempt)
                        .containsEntry("state", "ENDED")
                        .containsEntry("end_reason", "ALREADY_ANSWERED")
                        .containsEntry("claims", 0));
        assertThat(effectCount(answerKey(message))).isZero();
    }

    @Test
    void shouldRecordTheFoundPostOnTheAnswersOwnRowWithoutEndingItAgain() {
        String message = message();
        UUID request = ask(message);
        answer(request, new Outcome.Answered(new BasisRef(UUID.randomUUID())));

        assertThat(restore(new Covered(source(message), answerKey(message), "1700000001.000800")))
                .containsExactly(Map.entry(source(message), Restored.RESTORED));

        assertThat(effect(answerKey(message))).containsEntry("outcome", null);
        assertThat(coverage(message))
                .containsEntry("delivery_key", answerKey(message))
                .containsEntry("post_ts", "1700000001.000800");
        assertThat(requestRow(request)).containsEntry("state", "ANSWERED").containsEntry("end_reason", null);
    }

    @Test
    void shouldRestoreKeysInAscendingSourceKeyOrder() {
        String first = message();
        String second = message();
        ask(first);
        ask(second);
        var later = source(first).compareTo(source(second)) > 0 ? first : second;
        var earlier = later.equals(first) ? second : first;

        var outcomes = restore(
                new Covered(source(later), "slack:v1:" + "3".repeat(40), "1700000001.000900"),
                new Covered(source(earlier), "slack:v1:" + "4".repeat(40), "1700000001.001000"));

        assertThat(outcomes.keySet()).containsExactly(source(earlier), source(later));
        assertThat(outcomes.values()).containsOnly(Restored.RESTORED);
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
            assertThat(fence.holdForAccountWrite(account)).isTrue();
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

    private AttemptLease held() {
        var leases = Objects.requireNonNull(new TransactionTemplate(transactions)
                .execute(status -> attempts.claim(account, WorkClass.INTERACTIVE, 1, LEASE)));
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

    private CommitResult commit(AttemptLease lease, Outcome outcome) {
        return Objects.requireNonNull(
                new TransactionTemplate(transactions).execute(status -> attempts.commit(lease, outcome)));
    }

    private UUID ask(String message) {
        var admission = admit(IngressKind.MESSAGE, "e" + message, message);
        return Objects.requireNonNull(((Admission.Admitted) admission).request())
                .requestId();
    }

    private Admission admit(IngressKind kind, String event, String message) {
        Instant now = Instant.now();
        var envelope = new IngressEnvelope(
                kind,
                new ProviderEventKey(binding, event),
                new VerifiedActor("U" + account, account),
                new Binding(workspace, binding, "T" + binding),
                new Audience(Transport.SLACK, binding, "D" + binding, null),
                new MessageRef(message, "1700000000.000100"),
                "provider-event:1",
                now,
                now);
        return Objects.requireNonNull(
                new TransactionTemplate(transactions).execute(status -> intake.admit(envelope, Producer.MENTOR)));
    }

    private Map<String, Restored> restore(Covered... covered) {
        return restore(account, covered);
    }

    private Map<String, Restored> restore(long asker, Covered... covered) {
        return Objects.requireNonNull(new TransactionTemplate(transactions)
                .execute(status -> restorer.restoreCoverage(workspace, asker, List.of(covered))));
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

    /** A coverage row for the question's source, as another answer's commit or an earlier restore would write it. */
    private void cover(String message, UUID request, String key, @Nullable String postTs) {
        owner.update("""
                INSERT INTO reply_coverage (workspace_id, source_key, account_id, request_id, delivery_key, post_ts)
                VALUES (?, ?, ?, ?, ?, ?)
                """, workspace, source(message), account, request, key, postTs);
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

    private double alreadyAnswered(String stage) {
        return meters.counter(MentorMetrics.ALREADY_ANSWERED, "stage", stage).count();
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
        owner.update("""
                UPDATE agent_action SET state = 'CANCELLED', stop_reason = 'WITHDRAWN', payload = NULL,
                       ended_at = clock_timestamp(), updated_at = clock_timestamp()
                 WHERE workspace_id = ? AND idempotency_key = ?
                """, workspace, key);
        owner.update("""
                UPDATE mentor_effect SET outcome = ?, settled_at = clock_timestamp(),
                       outcome_reason = CASE WHEN ? = 'REFUSED' THEN 'NOTICE_FAILED' END,
                       outcome_provider_ref = CASE WHEN ? = 'DELIVERED' THEN '1700000000.000200' END
                 WHERE account_id = ? AND effect_key = ?
                """, outcome, outcome, outcome, account, key);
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
        IdentityProvider slack = providers
                .findByTypeAndServerUrl(IdentityProviderType.SLACK, "https://slack.com")
                .orElseGet(() -> providers.save(new IdentityProvider(IdentityProviderType.SLACK, "https://slack.com")));
        Identity identity = new Identity();
        identity.setAccount(saved);
        identity.setProviderId(Objects.requireNonNull(slack.getId()));
        identity.setProviderUserKey("mentor-asker-" + saved.getId());
        identities.saveAndFlush(identity);
        return Objects.requireNonNull(saved.getId());
    }
}

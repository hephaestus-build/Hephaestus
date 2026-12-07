package de.tum.cit.aet.hephaestus.mentor.runtime;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatIllegalArgumentException;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.spy;
import static org.mockito.Mockito.when;

import de.tum.cit.aet.hephaestus.core.action.AgentActions;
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
import de.tum.cit.aet.hephaestus.mentor.runtime.MentorAttempt.WorkClass;
import de.tum.cit.aet.hephaestus.mentor.spi.Admission;
import de.tum.cit.aet.hephaestus.mentor.spi.Audience;
import de.tum.cit.aet.hephaestus.mentor.spi.AuthorityScope;
import de.tum.cit.aet.hephaestus.mentor.spi.BasisRef;
import de.tum.cit.aet.hephaestus.mentor.spi.Binding;
import de.tum.cit.aet.hephaestus.mentor.spi.IngressEnvelope;
import de.tum.cit.aet.hephaestus.mentor.spi.IngressKind;
import de.tum.cit.aet.hephaestus.mentor.spi.MentorAuthorization;
import de.tum.cit.aet.hephaestus.mentor.spi.MentorEvidenceBasis;
import de.tum.cit.aet.hephaestus.mentor.spi.MentorSourceEvidence;
import de.tum.cit.aet.hephaestus.mentor.spi.MessageRef;
import de.tum.cit.aet.hephaestus.mentor.spi.PersonalModelAdmission;
import de.tum.cit.aet.hephaestus.mentor.spi.Producer;
import de.tum.cit.aet.hephaestus.mentor.spi.ProviderEventKey;
import de.tum.cit.aet.hephaestus.mentor.spi.Route;
import de.tum.cit.aet.hephaestus.mentor.spi.ScopeStamp;
import de.tum.cit.aet.hephaestus.mentor.spi.Transport;
import de.tum.cit.aet.hephaestus.mentor.spi.VerifiedActor;
import de.tum.cit.aet.hephaestus.testconfig.BaseIntegrationTest;
import de.tum.cit.aet.hephaestus.testconfig.PostgreSQLTestContainer;
import de.tum.cit.aet.hephaestus.testconfig.WorkspaceTestFixtures;
import de.tum.cit.aet.hephaestus.workspace.WorkspaceRepository;
import java.sql.Timestamp;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.BrokenBarrierException;
import java.util.concurrent.CyclicBarrier;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.ThreadLocalRandom;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import java.util.concurrent.atomic.AtomicInteger;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.support.StaticListableBeanFactory;
import org.springframework.dao.CannotAcquireLockException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * B3: a person's effect intents. Intake writes a question's receipt and, once per person and binding, the notice; the
 * commit writes the one terminal effect; an eligible contact decision writes an unprompted notice. Each intent is one
 * effect row and one outbox action keyed by the effect key, and a replay adds neither. B1b: an answer's words go into
 * the request's answer message, in the person's Slack place, in the same transaction as its effect.
 */
class MentorEffectIntentsIntegrationTest extends BaseIntegrationTest {
    private static final Duration LEASE = Duration.ofMinutes(2);

    @Autowired
    private MentorSourceRepository rows;

    @Autowired
    private MentorAttemptRepository attemptRows;

    @Autowired
    private MentorSourceEvidence sourceEvidence;

    @Autowired
    private MentorEffectRepository effectRows;

    @Autowired
    private AgentActions actions;

    @Autowired
    private SystemSecrets secrets;

    @Autowired
    private PersonDataCopyFence copies;

    @Autowired
    private PersonDataWriteFence fence;

    @Autowired
    private OwnerScope owners;

    @Autowired
    private PlatformTransactionManager transactions;

    @Autowired
    private MentorAnswers answers;

    /** The application role, so row-level security applies to the binding of the caller's transaction. */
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

    private MentorAuthorization authorization;
    private MentorEvidenceBasis basis;
    /** What the authorization port answers for a stored stamp; false is a revoke. */
    private volatile boolean authorized = true;
    /** Whether a writer holds an authority guard through every read of a recheck. */
    private volatile boolean busy;

    /** Whether intake's capture admits the asker; false refuses an edit. */
    private volatile boolean capturing = true;

    @BeforeEach
    void setUp() {
        workspace = Objects.requireNonNull(workspaces
                .saveAndFlush(WorkspaceTestFixtures.activeWorkspace("mentor-intents-" + UUID.randomUUID()))
                .getId());
        account = linkedAccount();
        authorization = mock(MentorAuthorization.class);
        when(authorization.captureSlack(any(), any(), any())).thenAnswer(call -> {
            if (!capturing) return new MentorAuthorization.Capture.Refused();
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
                        : authorized ? MentorAuthorization.Recheck.CURRENT : MentorAuthorization.Recheck.STALE);
        basis = mock(MentorEvidenceBasis.class);
        when(basis.isCurrentForAttempt(any(), any(), any(), any(), anyLong())).thenReturn(true);
        effects = new MentorEffects(effectRows, actions, secrets, authorization);
        intake = new MentorIntake(
                rows,
                fence,
                owners,
                authorization,
                mock(MentorAppQuestionRepository.class),
                mock(MentorPlaceRepository.class),
                mock(MentorAccountAppPlaces.class),
                mock(PersonalModelAdmission.class),
                effects,
                event -> {},
                (kind, refs) -> {});
        attempts = wiring(effects);
    }

    /** The runtime whose question rules write effects through {@code writer}. */
    private MentorAttempts wiring(MentorEffects writer) {
        // No personal admission is wired, so a prepare refuses the route and the question gets its fixed failure.
        var rules = new MessageKindRules(
                authorization,
                new StaticListableBeanFactory(Map.of("basis", basis)).getBeanProvider(MentorEvidenceBasis.class),
                new StaticListableBeanFactory().getBeanProvider(PersonalModelAdmission.class),
                mock(PersonalTurnCommitments.class),
                writer,
                answers);
        return new MentorAttempts(
                attemptRows, copies, fence, owners, authorization, sourceEvidence, List.of(rules), event -> {});
    }

    @Test
    void shouldWriteTheNoticeAndASuppressedReceiptForAPersonsFirstQuestionOnABinding() {
        String message = message();
        UUID request = ask(message);

        String noticeKey = "notice:" + account + ":" + binding;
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

        var receipt = effect("request:" + request + ":receipt");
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
        assertThat(actionCount("request:" + request + ":receipt")).isZero();
    }

    @Test
    void shouldWriteADelayedReceiptAndNoSecondNoticeForALaterQuestion() {
        ask(message());
        UUID request = ask(message());

        String key = "request:" + request + ":receipt";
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
        String key = "notice:" + account + ":" + binding;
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
        String key = "notice:" + account + ":" + binding;
        Object ended = effect(key).get("id");
        endNotice(key, outcome);

        UUID request = ask(message());

        var notice = effect(key);
        assertThat(notice.get("id")).isNotEqualTo(ended);
        assertThat(notice).containsEntry("outcome", null);
        assertThat(action(key))
                .containsEntry("id", notice.get("action_id"))
                .containsEntry("state", "ADMITTED")
                .containsEntry(
                        "effect_id", Objects.requireNonNull(notice.get("id")).toString());
        assertThat(effect("request:" + request + ":receipt"))
                .as("the new notice is the question's receipt")
                .containsEntry("outcome", "REFUSED")
                .containsEntry("outcome_reason", "SUPPRESSED")
                .containsEntry("action_id", null);
    }

    @Test
    void shouldKeepADeliveredNoticeAndWriteADelayedReceipt() {
        ask(message());
        String key = "notice:" + account + ":" + binding;
        Object delivered = effect(key).get("id");
        endNotice(key, "DELIVERED");

        UUID request = ask(message());

        assertThat(effect(key)).containsEntry("id", delivered).containsEntry("outcome", "DELIVERED");
        assertThat(effect("request:" + request + ":receipt")).containsEntry("outcome", null);
        assertThat(actionCount("request:" + request + ":receipt")).isOne();
    }

    @Test
    void shouldDeriveEachMarkerFromItsKeyUnderTheInstanceKey() {
        UUID request = ask(message());

        String key = "request:" + request + ":receipt";
        assertThat(effect(key).get("marker")).isEqualTo(secrets.mac(MentorEffects.MARKER_PURPOSE, key));
        assertThat(secrets.mac(MentorEffects.MARKER_PURPOSE, key)).hasSize(64);
    }

    @Test
    void shouldWriteOneTerminalEffectAndOneActionKeyedByTheEffectKeyWhenAnAnswerCommits() {
        UUID request = ask(message());
        var basis = new BasisRef(UUID.randomUUID());

        assertThat(answer(request, new Outcome.Answered(basis, "The answer")))
                .isEqualTo(new CommitResult.Settled(MentorAttempt.EndReason.ANSWERED, MentorRequest.State.ANSWERED));

        String key = "request:" + request + ":terminal";
        var terminal = effect(key);
        var receipt = effect("request:" + request + ":receipt");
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

    /** B1b: the answer, its place and its effect commit together, and the effect's proof finds the answer by request. */
    @Test
    void shouldStoreTheAnswerInThePersonsDmPlaceWithItsEffectWhenAnAnswerCommits() {
        UUID request = ask(message());

        assertThat(answer(request, new Outcome.Answered(new BasisRef(UUID.randomUUID()), "Start with one goal.")))
                .isEqualTo(new CommitResult.Settled(MentorAttempt.EndReason.ANSWERED, MentorRequest.State.ANSWERED));

        var answer = answerOf(request);
        assertThat(answer)
                .containsEntry("account_id", account)
                .containsEntry("text", "Start with one goal.")
                .containsEntry("parent_message_id", null)
                .containsEntry("seq", 1L)
                .containsEntry(
                        "native_id", Objects.requireNonNull(answer.get("id")).toString());
        assertThat(owner.queryForMap("SELECT * FROM mentor_place WHERE id = ?", answer.get("place_id")))
                .containsEntry("account_id", account)
                .containsEntry("kind", "SLACK_DM")
                .containsEntry("workspace_id", workspace)
                .containsEntry("binding_id", binding)
                .containsEntry("container_id", "D" + binding)
                .containsEntry("thread_root", null)
                .containsEntry("last_seq", 1L);
        assertThat(effect("request:" + request + ":terminal")).containsEntry("kind", "ANSWER");
    }

    /** B1b: a question in a DM thread is answered in the thread's place, and a later answer there is numbered next. */
    @Test
    void shouldStoreEachAnswerInTheDmThreadsPlaceInOrder() {
        String root = "1700000000.000100";
        UUID first = askInThread(message(), root);
        answer(first, new Outcome.Answered(new BasisRef(UUID.randomUUID()), "First"));
        UUID second = askInThread(message(), root);
        answer(second, new Outcome.Answered(new BasisRef(UUID.randomUUID()), "Second"));

        var place = answerOf(first).get("place_id");
        assertThat(answerOf(second)).containsEntry("place_id", place).containsEntry("seq", 2L);
        assertThat(owner.queryForMap("SELECT * FROM mentor_place WHERE id = ?", place))
                .containsEntry("kind", "SLACK_DM_THREAD")
                .containsEntry("container_id", "D" + binding)
                .containsEntry("thread_root", root);
    }

    /** B1b: a commit that fails after the answer was written keeps no answer, no place and no effect. */
    @Test
    void shouldKeepNoAnswerPlaceOrEffectWhenTheCommitRollsBackAfterTheAnswer() {
        UUID request = ask(message());
        AttemptLease lease = held();
        MentorEffects failing = spy(effects);
        AtomicInteger written = new AtomicInteger(-1);
        doAnswer(call -> {
                    // In the commit's transaction, after the answer and before the effect.
                    written.set(Objects.requireNonNull(jdbc.queryForObject(
                            "SELECT count(*) FROM mentor_message WHERE request_id = ? AND kind = 'ANSWER'",
                            Integer.class,
                            request)));
                    throw new CannotAcquireLockException("A writer holds a mentor authority guard");
                })
                .when(failing)
                .settled(any(), any(), any());

        assertThatThrownBy(() -> new TransactionTemplate(transactions)
                        .execute(status -> wiring(failing)
                                .commit(lease, new Outcome.Answered(new BasisRef(UUID.randomUUID()), "Lost"))))
                .isInstanceOf(CannotAcquireLockException.class);

        assertThat(written).hasValue(1);
        assertThat(answerCount(request)).isZero();
        assertThat(owner.queryForObject(
                        "SELECT count(*) FROM mentor_place WHERE account_id = ? AND binding_id = ?",
                        Integer.class,
                        account,
                        binding))
                .isZero();
        assertThat(effectCount("request:" + request + ":terminal")).isZero();
    }

    /** B1b: two answers that race to create the person's DM place both land in the one place, numbered apart. */
    @Test
    void shouldPutTwoAnswersThatRaceForANewPlaceInTheSamePlace() throws Exception {
        List<UUID> requests = List.of(ask(message()), ask(message()));
        var barrier = new CyclicBarrier(2);
        try (var pool = Executors.newFixedThreadPool(2)) {
            List<Future<?>> writes = requests.stream()
                    .<Future<?>>map(request ->
                            pool.submit(() -> new TransactionTemplate(transactions).executeWithoutResult(status -> {
                                owners.ofJob(account);
                                var row = attemptRows
                                        .requestOf(account, OwnerKind.PERSONAL, request)
                                        .orElseThrow();
                                await(barrier);
                                answers.write(row, "Raced");
                            })))
                    .toList();
            for (var write : writes) write.get(30, TimeUnit.SECONDS);
        }

        var first = answerOf(requests.get(0));
        var second = answerOf(requests.get(1));
        assertThat(second.get("place_id")).isEqualTo(first.get("place_id"));
        assertThat(List.of(first.get("seq"), second.get("seq"))).containsExactlyInAnyOrder(1L, 2L);
    }

    @Test
    void shouldSuppressAnUnsentReceiptWhenTheAnswerCommits() {
        answer(ask(message()), new Outcome.Answered(new BasisRef(UUID.randomUUID()), "The answer"));
        UUID request = ask(message());

        answer(request, new Outcome.Answered(new BasisRef(UUID.randomUUID()), "The answer"));

        assertThat(effect("request:" + request + ":receipt"))
                .containsEntry("outcome", "REFUSED")
                .containsEntry("outcome_reason", "SUPPRESSED");
    }

    @Test
    void shouldLeaveAReceiptWhoseActionAlreadyRanWhenTheAnswerCommits() {
        answer(ask(message()), new Outcome.Answered(new BasisRef(UUID.randomUUID()), "The answer"));
        UUID request = ask(message());
        String key = "request:" + request + ":receipt";
        owner.update("UPDATE agent_action SET attempts = 1 WHERE idempotency_key = ?", key);

        answer(request, new Outcome.Answered(new BasisRef(UUID.randomUUID()), "The answer"));

        assertThat(effect(key)).containsEntry("outcome", null);
        assertThat(effect("request:" + request + ":terminal")).containsEntry("kind", "ANSWER");
    }

    @Test
    void shouldAddNothingWhenTheCommitIsReplayed() {
        UUID request = ask(message());
        AttemptLease lease = held();
        var answered = new Outcome.Answered(new BasisRef(UUID.randomUUID()), "The answer");
        commit(lease, answered);
        String key = "request:" + request + ":terminal";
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

    @Test
    void shouldWriteNoTerminalEffectWhenAStopSettlesTheQuestion() {
        String message = message();
        UUID request = ask(message);
        AttemptLease lease = held();
        admit(IngressKind.CONTROL_STOP, "s" + message, message);

        assertThat(commit(lease, new Outcome.Answered(new BasisRef(UUID.randomUUID()), "The answer")))
                .isEqualTo(new CommitResult.Settled(MentorAttempt.EndReason.FENCED, MentorRequest.State.STOPPED));
        assertThat(answerCount(request)).isZero();
        assertThat(actionCount("request:" + request + ":terminal")).isZero();
        assertThat(owner.queryForObject(
                        "SELECT count(*) FROM mentor_effect WHERE account_id = ? AND effect_key = ?",
                        Integer.class,
                        account,
                        "request:" + request + ":terminal"))
                .isZero();
    }

    @Test
    void shouldWriteNoTerminalEffectButSuppressTheReceiptWhenTheAskerLostTheirAuthority() {
        answer(ask(message()), new Outcome.Answered(new BasisRef(UUID.randomUUID()), "The answer"));
        UUID request = ask(message());
        AttemptLease lease = held();
        authorized = false;

        assertThat(commit(lease, new Outcome.Answered(new BasisRef(UUID.randomUUID()), "The answer")))
                .isEqualTo(new CommitResult.Settled(
                        MentorAttempt.EndReason.AUTHORIZATION_CHANGED, MentorRequest.State.FAILED));
        assertThat(effectCount("request:" + request + ":terminal")).isZero();
        assertThat(actionCount("request:" + request + ":terminal")).isZero();
        assertThat(effect("request:" + request + ":receipt"))
                .containsEntry("outcome", "REFUSED")
                .containsEntry("outcome_reason", "SUPPRESSED");
    }

    @Test
    void shouldWriteTheFixedFailureWhenTheControlPassEndsAQuestionThatRanOutOfWorkTime() {
        UUID request = ask(message());
        AttemptLease lease = held();
        owner.update(
                "UPDATE mentor_attempt SET deadline = now() - interval '1 second' WHERE id = ?", lease.attemptId());
        String key = "request:" + request + ":terminal";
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
    }

    @Test
    void shouldWriteTheFixedFailureWhenPrepareRefusesTheQuestionsRoute() {
        UUID request = ask(message());
        var leases = Objects.requireNonNull(new TransactionTemplate(transactions)
                .execute(status -> attempts.claim(account, WorkClass.INTERACTIVE, 1, LEASE)));
        AttemptLease lease = leases.getFirst();

        var prepared = new TransactionTemplate(transactions).execute(status -> attempts.prepare(lease));

        assertThat(prepared)
                .isInstanceOfSatisfying(
                        PrepareResult.Refused.class,
                        refused -> assertThat(refused.request()).isEqualTo(MentorRequest.State.FAILED));
        assertThat(effect("request:" + request + ":terminal"))
                .containsEntry("kind", "TERMINAL_FAILURE")
                .containsEntry("basis_id", null);
        assertThat(actionCount("request:" + request + ":terminal")).isOne();
    }

    /** Claims the question's attempt, freezes its route and binds an observation, then commits {@code outcome}. */
    @Test
    void shouldWriteOneUnpromptedNoticeAndItsActionForADecisionAndNothingOnItsRetry() {
        Optional<UUID> written = unprompted(effects, "decision-1");
        Optional<UUID> retried = unprompted(effects, "decision-1");

        String key = "unprompted:" + account + ":decision-1";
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

        assertThat(unprompted(new MentorEffects(effectRows, actions, secrets, refusing), "refused"))
                .isEmpty();
        assertThatThrownBy(() -> unprompted(new MentorEffects(effectRows, actions, secrets, busy), "busy"))
                .as("a busy guard fails the transaction for a retry, and is no refusal")
                .isInstanceOf(CannotAcquireLockException.class);
        assertThat(owner.queryForObject(
                        "SELECT count(*) FROM mentor_effect WHERE account_id = ? AND kind = 'UNPROMPTED_NOTICE'",
                        Integer.class,
                        account))
                .isZero();
    }

    @Test
    void shouldRefuseAnUnpromptedNoticeKeyThatDoesNotFitTheEffectKey() {
        var where = new Binding(workspace, binding, "T" + binding);
        Instant deadline = Instant.now().plusSeconds(60);

        assertThatIllegalArgumentException()
                .isThrownBy(() -> new MentorEffects.UnpromptedNotice(account, where, "U1", "", deadline));
        assertThatIllegalArgumentException()
                .isThrownBy(() -> new MentorEffects.UnpromptedNotice(
                        account, where, "U1", "k".repeat(MentorEffects.MAX_UNPROMPTED_KEY + 1), deadline));
        assertThat(MentorEffects.slackTs(Instant.parse("2026-12-02T12:00:00.000042Z")))
                .isEqualTo("1796212800.000042");
    }

    /** What the sending unit does: the write fence, the owner bound and its row locked, then the notice. */
    private Optional<UUID> unprompted(MentorEffects writer, String decision) {
        var notice = new MentorEffects.UnpromptedNotice(
                account,
                new Binding(workspace, binding, "T" + binding),
                "U" + account,
                decision,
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

    /**
     * B1b: an edit that authority refused moves the question's revision but not its version. The answer to the older
     * text records nothing, and the request fails with its fixed notice (R2 § 2.1).
     */
    @Test
    void shouldFailTheQuestionWithItsNoticeWhenARefusedEditMovedItAfterTheClaim() {
        String message = message();
        UUID request = ask(message);
        AttemptLease lease = held();
        capturing = false;
        edit(message, "1700000000.000200");

        assertThat(commit(lease, new Outcome.Answered(new BasisRef(UUID.randomUUID()), "The answer")))
                .isEqualTo(new CommitResult.Settled(
                        MentorAttempt.EndReason.AUTHORIZATION_CHANGED, MentorRequest.State.FAILED));

        assertThat(owner.queryForMap("SELECT state, end_reason, version FROM mentor_request WHERE id = ?", request))
                .containsEntry("state", "FAILED")
                .containsEntry("end_reason", "AUTHORIZATION_CHANGED")
                .containsEntry("version", 1);
        assertThat(answerCount(request)).isZero();
        assertThat(effect("request:" + request + ":terminal")).containsEntry("kind", "TERMINAL_FAILURE");
    }

    /**
     * B1b: an attempt of an older version that commits after the newer version's attempt answered is fenced. The
     * request keeps the one answer that the newer attempt wrote, and the late commit neither writes a second one nor
     * fails.
     */
    @Test
    void shouldFenceALateCommitOfAnOlderVersionAfterTheNewerVersionAnswered() {
        String message = message();
        UUID request = ask(message);
        AttemptLease older = held();
        edit(message, "1700000000.000300");
        AttemptLease newer = held();
        assertThat(newer.requestVersion()).isEqualTo(2);

        assertThat(commit(newer, new Outcome.Answered(new BasisRef(UUID.randomUUID()), "The newer answer")))
                .isEqualTo(new CommitResult.Settled(MentorAttempt.EndReason.ANSWERED, MentorRequest.State.ANSWERED));
        assertThat(commit(older, new Outcome.Answered(new BasisRef(UUID.randomUUID()), "The older answer")))
                .isEqualTo(new CommitResult.Settled(MentorAttempt.EndReason.FENCED, MentorRequest.State.ANSWERED));

        assertThat(owner.queryForList(
                        "SELECT text FROM mentor_message WHERE request_id = ? AND kind = 'ANSWER'",
                        String.class,
                        request))
                .containsExactly("The newer answer");
        assertThat(effectCount("request:" + request + ":terminal")).isOne();
    }

    /** An edit of the question to {@code revision}; intake admits it while {@link #capturing} holds. */
    private void edit(String message, String revision) {
        Instant now = Instant.now();
        var envelope = new IngressEnvelope(
                IngressKind.MESSAGE_EDITED,
                new ProviderEventKey(binding, "e" + revision + message),
                new VerifiedActor("U" + account, account),
                new Binding(workspace, binding, "T" + binding),
                new Audience(Transport.SLACK, binding, "D" + binding, null),
                new MessageRef(message, revision),
                "provider-event:1",
                now,
                now);
        new TransactionTemplate(transactions).execute(status -> intake.admit(envelope, Producer.MENTOR));
    }

    private AttemptLease held() {
        var leases = Objects.requireNonNull(new TransactionTemplate(transactions)
                .execute(status -> attempts.claim(account, WorkClass.INTERACTIVE, 1, LEASE)));
        assertThat(leases).hasSize(1);
        AttemptLease lease = leases.getFirst();
        owner.update("""
                UPDATE mentor_attempt SET route_payer = 'WORKSPACE', route_workspace_id = ?, route_model_id = 7,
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
        return askInThread(message, null);
    }

    private UUID askInThread(String message, @Nullable String root) {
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

    private Map<String, @Nullable Object> answerOf(UUID request) {
        return owner.queryForMap("SELECT * FROM mentor_message WHERE request_id = ? AND kind = 'ANSWER'", request);
    }

    private int answerCount(UUID request) {
        return Objects.requireNonNull(owner.queryForObject(
                "SELECT count(*) FROM mentor_message WHERE request_id = ? AND kind = 'ANSWER'",
                Integer.class,
                request));
    }

    private static void await(CyclicBarrier barrier) {
        try {
            barrier.await(30, TimeUnit.SECONDS);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new IllegalStateException(e);
        } catch (BrokenBarrierException | TimeoutException e) {
            throw new IllegalStateException(e);
        }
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

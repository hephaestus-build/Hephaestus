package de.tum.cit.aet.hephaestus.mentor.runtime;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import de.tum.cit.aet.hephaestus.accounts.auth.domain.Account;
import de.tum.cit.aet.hephaestus.accounts.auth.domain.AccountRepository;
import de.tum.cit.aet.hephaestus.accounts.auth.domain.Identity;
import de.tum.cit.aet.hephaestus.accounts.auth.domain.IdentityRepository;
import de.tum.cit.aet.hephaestus.accounts.identity.IdentityProvider;
import de.tum.cit.aet.hephaestus.accounts.identity.IdentityProviderRepository;
import de.tum.cit.aet.hephaestus.accounts.identity.spi.IdentityProviderType;
import de.tum.cit.aet.hephaestus.accounts.privacy.spi.OwnerScope;
import de.tum.cit.aet.hephaestus.accounts.privacy.spi.PersonDataCopyFence;
import de.tum.cit.aet.hephaestus.accounts.privacy.spi.PersonDataWriteFence;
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
import de.tum.cit.aet.hephaestus.mentor.spi.EffectOutcome;
import de.tum.cit.aet.hephaestus.mentor.spi.EffectRef;
import de.tum.cit.aet.hephaestus.mentor.spi.IngressEnvelope;
import de.tum.cit.aet.hephaestus.mentor.spi.IngressKind;
import de.tum.cit.aet.hephaestus.mentor.spi.MentorAuthorization;
import de.tum.cit.aet.hephaestus.mentor.spi.MentorEvidenceBasis;
import de.tum.cit.aet.hephaestus.mentor.spi.MentorSourceEvidence;
import de.tum.cit.aet.hephaestus.mentor.spi.MessageRef;
import de.tum.cit.aet.hephaestus.mentor.spi.Producer;
import de.tum.cit.aet.hephaestus.mentor.spi.Proof;
import de.tum.cit.aet.hephaestus.mentor.spi.ProofRefusal;
import de.tum.cit.aet.hephaestus.mentor.spi.ProviderEventKey;
import de.tum.cit.aet.hephaestus.mentor.spi.ProviderObservation;
import de.tum.cit.aet.hephaestus.mentor.spi.RenderProjection;
import de.tum.cit.aet.hephaestus.mentor.spi.ReplyCoverage;
import de.tum.cit.aet.hephaestus.mentor.spi.RequestRef;
import de.tum.cit.aet.hephaestus.mentor.spi.RetractReason;
import de.tum.cit.aet.hephaestus.mentor.spi.Route;
import de.tum.cit.aet.hephaestus.mentor.spi.ScopeStamp;
import de.tum.cit.aet.hephaestus.mentor.spi.Transport;
import de.tum.cit.aet.hephaestus.mentor.spi.VerifiedActor;
import de.tum.cit.aet.hephaestus.testconfig.BaseIntegrationTest;
import de.tum.cit.aet.hephaestus.testconfig.PostgreSQLTestContainer;
import de.tum.cit.aet.hephaestus.testconfig.WorkspaceTestFixtures;
import de.tum.cit.aet.hephaestus.workspaces.WorkspaceRepository;
import de.tum.cit.aet.hephaestus.workspaces.spi.WorkspaceLocks;
import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ThreadLocalRandom;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.support.StaticListableBeanFactory;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * B7: the proof of a person's effects and their settlement. The proof answers {@code DEADLINE_PASSED} before every
 * refusal that waits, follows the request for a receipt by its state and delivery generation, makes an answer wait for
 * the delivered notice, and renders an answer only from its committed text. A settlement keeps its first outcome, and a
 * notice that ends undelivered while an answer waits is re-armed, so that answer still goes out.
 */
class MentorEffectProofsIntegrationTest extends BaseIntegrationTest {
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
    private PersonDataCopyFence copies;

    @Autowired
    private PersonDataWriteFence fence;

    @Autowired
    private OwnerScope owners;

    @Autowired
    private PlatformTransactionManager transactions;

    @Autowired
    private WorkspaceRepository workspaces;

    @Autowired
    private AccountRepository accounts;

    @Autowired
    private IdentityRepository identities;

    @Autowired
    private IdentityProviderRepository providers;

    @Autowired
    private MentorEffectErasure erasure;

    @Autowired
    private ReplyCoverage coverage;

    @Autowired
    private ReplyCoverageRepository coverageRows;

    /** The table owner, which row-level security does not limit. */
    private final JdbcTemplate owner = PostgreSQLTestContainer.ownerJdbc();

    private final long binding = ThreadLocalRandom.current().nextLong(1_000_000, Long.MAX_VALUE);
    private final SimpleMeterRegistry meters = new SimpleMeterRegistry();
    private long workspace;
    private long account;
    private MentorIntake intake;
    private MentorAttempts attempts;
    private MentorEffects effects;
    private MentorAuthorization authorization;
    private MentorEvidenceBasis basis;
    /** What the authorization port answers for a stored stamp; false is a revoke. */
    private volatile boolean authorized = true;

    @BeforeEach
    void setUp() {
        workspace = Objects.requireNonNull(workspaces
                .saveAndFlush(WorkspaceTestFixtures.activeWorkspace("mentor-proofs-" + UUID.randomUUID()))
                .getId());
        account = linkedAccount();
        authorization = mock(MentorAuthorization.class);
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
                .thenAnswer(
                        call -> authorized ? MentorAuthorization.Recheck.CURRENT : MentorAuthorization.Recheck.STALE);
        basis = mock(MentorEvidenceBasis.class);
        when(basis.isCurrentForAttempt(any(), any(), any(), any(), anyLong())).thenReturn(true);
        when(basis.isCurrent(any(), any(), any(), any())).thenReturn(true);
        effects = new MentorEffects(
                effectRows,
                places,
                actions,
                revisions,
                authorization,
                coverage,
                coverageRows,
                meters,
                Clock.systemUTC());
        var rules = new MessageKindRules(
                authorization,
                bases(),
                new StaticListableBeanFactory().getBeanProvider(PersonalModelAdmission.class),
                mock(PersonalTurnCommitments.class),
                effects);
        intake = new MentorIntake(
                rows, fence, owners, authorization, effects, mock(MentorTeamAttempts.class), Clock.systemUTC());
        attempts = new MentorAttempts(
                attemptRows,
                copies,
                workspaceLocks,
                fence,
                owners,
                authorization,
                sourceEvidence,
                List.of(rules),
                signals,
                exhausted,
                endings);
    }

    @Test
    void shouldRenderTheRetentionNoticeAsItsFixedText() {
        ask(message());

        var proof = check(proofs(Duration.ZERO), notice());

        assertThat(proof).isInstanceOfSatisfying(Proof.Allowed.class, allowed -> {
            assertThat(allowed.render()).isEqualTo(new RenderProjection.FixedText(EffectKind.RETENTION_NOTICE));
            assertThat(allowed.intent().key()).isEqualTo(noticeKey());
            assertThat(allowed.intent().request()).isNull();
        });
    }

    @Test
    void shouldNameTheEffectsRouteAndItsActionsLeaseForTheTransportsRead() {
        ask(message());
        UUID notice = notice();

        var target = new TransactionTemplate(transactions)
                .execute(status -> proofs(Duration.ZERO).observationTarget(new EffectRef(notice)));

        assertThat(target).hasValueSatisfying(found -> {
            assertThat(found.ref()).isEqualTo(new EffectRef(notice));
            assertThat(found.kind()).isEqualTo(EffectKind.RETENTION_NOTICE);
            assertThat(found.route().fingerprint())
                    .isEqualTo(effect(noticeKey()).get("route_fingerprint"));
            assertThat(found.leaseEpoch())
                    .isEqualTo(owner.queryForObject(
                            "SELECT lease_epoch FROM agent_action WHERE workspace_id = ? AND idempotency_key = ?",
                            Long.class,
                            workspace,
                            noticeKey()));
            assertThat(found.readerEpoch()).isEqualTo(5);
        });
    }

    /** A restore reads back an effect's own post, and for its retract the post that the retract removes. */
    @Test
    void shouldNameThePostThatARestoreReadsBackForAnEffectAndForItsRetract() {
        ask(message());
        UUID notice = notice();
        settle(notice, new EffectOutcome.Delivered("1700000001.000100"));
        UUID retract = Objects.requireNonNull(new TransactionTemplate(transactions).execute(status -> {
                    owners.ofJob(account);
                    return effects.retractPersonal(account);
                }))
                .getFirst()
                .retract()
                .effectId();
        var row = effect(noticeKey());
        var proofs = proofs(Duration.ZERO);

        assertThat(proofs.restoreReadback(new EffectRef(notice))).hasValueSatisfying(read -> {
            assertThat(read.kind()).isEqualTo(EffectKind.RETENTION_NOTICE);
            assertThat(read.key()).isEqualTo(noticeKey());
            assertThat(read.providerRef()).isNull();
            assertThat(read.route().fingerprint()).isEqualTo(row.get("route_fingerprint"));
        });
        assertThat(proofs.restoreReadback(new EffectRef(retract))).hasValueSatisfying(read -> {
            assertThat(read.kind()).isEqualTo(EffectKind.RETRACT);
            assertThat(read.key()).isEqualTo(noticeKey());
            assertThat(read.providerRef()).isEqualTo("1700000001.000100");
            assertThat(read.route().fingerprint()).isEqualTo(row.get("route_fingerprint"));
        });
        assertThat(proofs.restoreReadback(new EffectRef(UUID.randomUUID()))).isEmpty();
    }

    /**
     * A restore reads Slack by the key that the send wrote into the post: the answer's own key, and the same key for
     * the retract that removes the answer's post (ADR 0151).
     */
    @Test
    void shouldReadBackAnAnswerAndItsRetractByTheKeyThatTheSendWrote() {
        String message = message();
        answered(ask(message));
        UUID answer = id(answerKey(message));
        settle(notice(), new EffectOutcome.Delivered("1700000001.000100"));
        String written = switch (check(proofs(Duration.ZERO), answer)) {
            case Proof.Allowed allowed -> allowed.intent().key();
            case Proof.Refused refused -> throw new AssertionError("The answer was refused: " + refused.reason());
        };
        settle(answer, new EffectOutcome.Delivered("1700000002.000100"));
        UUID retract = Objects.requireNonNull(new TransactionTemplate(transactions).execute(status -> {
                    owners.ofJob(account);
                    return effects.retractPersonal(account);
                }))
                .stream()
                .filter(pair -> pair.original().effectId().equals(answer))
                .findFirst()
                .orElseThrow()
                .retract()
                .effectId();
        var proofs = proofs(Duration.ZERO);

        assertThat(written).isEqualTo(answerKey(message));
        assertThat(proofs.restoreReadback(new EffectRef(answer))).hasValueSatisfying(read -> {
            assertThat(read.kind()).isEqualTo(EffectKind.ANSWER);
            assertThat(read.key()).isEqualTo(written);
            assertThat(read.providerRef()).isNull();
        });
        assertThat(proofs.restoreReadback(new EffectRef(retract))).hasValueSatisfying(read -> {
            assertThat(read.kind()).isEqualTo(EffectKind.RETRACT);
            assertThat(read.key()).isEqualTo(written);
            assertThat(read.providerRef()).isEqualTo("1700000002.000100");
        });
    }

    @Test
    void shouldRefuseAnEffectThatAlreadyHasAnOutcome() {
        String message = message();
        ask(message);
        settle(notice(), new EffectOutcome.Delivered("1700000001.000100"));

        assertThat(check(proofs(Duration.ZERO), notice())).isEqualTo(new Proof.Refused(ProofRefusal.STOPPED));
        assertThat(check(proofs(Duration.ZERO), id(receiptKey(message))))
                .as("the first question's receipt is written suppressed")
                .isEqualTo(new Proof.Refused(ProofRefusal.SUPPRESSED));
    }

    @Test
    void shouldMakeAnAnswerWaitForTheDeliveredNoticeAndThenRenderItsCommittedText() {
        String message = message();
        UUID request = ask(message);
        String text = "Keep the guard clause.\nThen return `result`.";
        var missing = meters.counter(MentorMetrics.ANSWER_TEXT_MISSING);
        double before = missing.count();

        answered(request, text);

        var stored = owner.queryForMap("""
                SELECT p.kind AS place_kind, p.workspace_id, p.binding_id, p.container_id, p.thread_root,
                       m.id, m.native_id, m.owner_kind, m.kind, m.text
                  FROM mentor_message m JOIN mentor_place p ON p.account_id = m.account_id AND p.id = m.place_id
                 WHERE m.account_id = ? AND m.request_id = ?
                """, account, request);
        assertThat(stored)
                .containsEntry("place_kind", "SLACK_DM")
                .containsEntry("workspace_id", workspace)
                .containsEntry("binding_id", binding)
                .containsEntry("container_id", "D" + binding)
                .containsEntry("thread_root", null)
                .containsEntry("owner_kind", "PERSONAL")
                .containsEntry("kind", "ANSWER")
                .containsEntry(
                        "native_id", Objects.requireNonNull(stored.get("id")).toString())
                .containsEntry("text", text);
        UUID answer = id(answerKey(message));

        assertThat(check(proofs(Duration.ZERO), answer)).isEqualTo(new Proof.Refused(ProofRefusal.NOTICE_UNCONFIRMED));

        settle(notice(), new EffectOutcome.Delivered("1700000001.000100"));

        assertThat(check(proofs(Duration.ZERO), answer)).isInstanceOfSatisfying(Proof.Allowed.class, allowed -> {
            assertThat(allowed.render()).isInstanceOfSatisfying(RenderProjection.Answer.class, rendered -> {
                assertThat(rendered.answerId()).isEqualTo(stored.get("id"));
                assertThat(rendered.text()).isEqualTo(text);
                assertThat(rendered.appContinuation()).isFalse();
            });
            assertThat(allowed.intent().basis()).isNotNull();
        });
        assertThat(missing.count()).isEqualTo(before);
    }

    /**
     * The window between commit and post: the answer is committed and could go out, then the person edits the question
     * into text that the transport's guard diverts. The answer to the earlier text is no longer posted.
     */
    @Test
    void shouldNotPostACommittedAnswerOnceItsQuestionIsEditedIntoDivertedText() {
        String message = message();
        answered(ask(message));
        settle(notice(), new EffectOutcome.Delivered("1700000001.000100"));
        UUID answer = id(answerKey(message));
        assertThat(check(proofs(Duration.ZERO), answer)).isInstanceOf(Proof.Allowed.class);

        assertThat(admitDiverted(IngressKind.MESSAGE_EDITED, "d" + message, message, "1700000002.000100"))
                .isInstanceOf(Admission.Admitted.class);

        assertThat(check(proofs(Duration.ZERO), answer)).isEqualTo(new Proof.Refused(ProofRefusal.STOPPED));
    }

    @Test
    void shouldRefuseAndCountAnAnswerWithoutItsCommittedTextAndNeverRenderIt() {
        String message = message();
        UUID request = ask(message);
        answered(request);
        assertThat(owner.update("DELETE FROM mentor_message WHERE account_id = ? AND request_id = ?", account, request))
                .isOne();
        settle(notice(), new EffectOutcome.Delivered("1700000001.000100"));

        var proof = check(proofs(Duration.ZERO), id(answerKey(message)));

        assertThat(proof).isEqualTo(new Proof.Refused(ProofRefusal.BASIS_INVALID));
        assertThat(meters.counter(MentorMetrics.ANSWER_TEXT_MISSING).count()).isEqualTo(1);
    }

    @Test
    void shouldRefuseAnAnswerWhoseAskerLostTheirAuthority() {
        String message = message();
        answered(ask(message));
        settle(notice(), new EffectOutcome.Delivered("1700000001.000100"));
        authorized = false;

        assertThat(check(proofs(Duration.ZERO), id(answerKey(message))))
                .isEqualTo(new Proof.Refused(ProofRefusal.AUTHORIZATION_CHANGED));
    }

    /** Each refusal that waits gives way to the deadline: only this answer ends a waiting effect in time. */
    @Test
    void shouldAnswerDeadlinePassedBeforeAnAnswerThatWaitsForItsNotice() {
        String message = message();
        answered(ask(message));
        UUID answer = id(answerKey(message));

        assertThat(check(proofs(Duration.ZERO), answer)).isEqualTo(new Proof.Refused(ProofRefusal.NOTICE_UNCONFIRMED));
        assertThat(check(proofs(Duration.ofDays(2)), answer))
                .isEqualTo(new Proof.Refused(ProofRefusal.DEADLINE_PASSED));
    }

    @Test
    void shouldAnswerDeadlinePassedBeforeAStaleObservation() {
        ask(message());
        Instant aged = Instant.now().minus(ProviderObservation.FRESH_FOR).minusSeconds(30);

        assertThat(check(proofs(Duration.ZERO), notice(), aged))
                .isEqualTo(new Proof.Refused(ProofRefusal.OBSERVATION_STALE));
        assertThat(check(proofs(Duration.ofDays(2)), notice(), aged))
                .isEqualTo(new Proof.Refused(ProofRefusal.DEADLINE_PASSED));
    }

    @Test
    void shouldAnswerDeadlinePassedBeforeAHeldRetract() {
        ask(message());
        UUID retract = Objects.requireNonNull(new TransactionTemplate(transactions).execute(status -> {
                    owners.ofJob(account);
                    return effects.retractPersonal(account);
                }))
                .getFirst()
                .retract()
                .effectId();

        assertThat(check(proofs(Duration.ZERO), retract)).isEqualTo(new Proof.Refused(ProofRefusal.HELD));
        assertThat(check(proofs(Duration.ofDays(8)), retract))
                .isEqualTo(new Proof.Refused(ProofRefusal.DEADLINE_PASSED));
    }

    /** Slack can report the delete while the answer is being posted: the removal waits, then names that post. */
    @Test
    void shouldHoldTheRetractOfADeletedQuestionUntilItsAnswerSettlesAndThenNameThePost() {
        String message = message();
        UUID request = ask(message);
        answered(request);
        UUID answer = id(answerKey(message));
        claimAction(answerKey(message));

        delete(message);
        UUID retract = id(questionRetractKey(answer));

        assertThat(check(proofs(Duration.ZERO), retract)).isEqualTo(new Proof.Refused(ProofRefusal.HELD));

        settle(answer, new EffectOutcome.Delivered("1700000002.000100"));

        assertThat(check(proofs(Duration.ZERO), retract)).isInstanceOfSatisfying(Proof.Allowed.class, allowed -> {
            assertThat(allowed.render())
                    .isEqualTo(new RenderProjection.Retract(
                            new EffectRef(answer),
                            answerKey(message),
                            "1700000002.000100",
                            RetractReason.QUESTION_DELETED));
            assertThat(allowed.intent().kind()).isEqualTo(EffectKind.RETRACT);
            assertThat(allowed.intent().request()).isEqualTo(new RequestRef(request, 1));
        });
    }

    @Test
    void shouldRetractThePostedAnswerOfADeletedQuestionOnceAndLeaveThePersonsNotice() {
        String message = message();
        answered(ask(message));
        UUID answer = id(answerKey(message));
        settle(notice(), new EffectOutcome.Delivered("1700000001.000100"));
        settle(answer, new EffectOutcome.Delivered("1700000002.000100"));

        delete(message);
        admit(IngressKind.MESSAGE_DELETED, "again" + message, message, "1700000000.000100");

        assertThat(owner.queryForList(
                        "SELECT retracts_effect_id FROM mentor_effect WHERE account_id = ? AND kind = 'RETRACT'",
                        UUID.class,
                        account))
                .containsExactly(answer);
        assertThat(effect(questionRetractKey(answer)))
                .containsEntry("retract_reason", "QUESTION_DELETED")
                .containsEntry("outcome", null);
    }

    @Test
    void shouldWithdrawTheUnsentAnswerOfADeletedQuestionInsteadOfRetractingIt() {
        String message = message();
        answered(ask(message));
        UUID answer = id(answerKey(message));

        delete(message);

        assertThat(effect(answerKey(message)))
                .containsEntry("outcome", "REFUSED")
                .containsEntry("outcome_reason", "WITHDRAWN");
        assertThat(retractsOf(answer)).isZero();
    }

    @Test
    void shouldKeepThePostedAnswerOfAStoppedQuestion() {
        String message = message();
        answered(ask(message));
        UUID answer = id(answerKey(message));
        settle(answer, new EffectOutcome.Delivered("1700000002.000100"));

        admit(IngressKind.CONTROL_STOP, "s" + message, message, "1700000000.000100");

        assertThat(retractsOf(answer)).isZero();
    }

    /** The person may be gone when their posts are removed, so the proof needs neither their authority nor readers. */
    @Test
    void shouldAllowARetractWithoutReadersAfterTheAskersAuthorityEnded() {
        String message = message();
        answered(ask(message));
        UUID answer = id(answerKey(message));
        settle(answer, new EffectOutcome.Delivered("1700000002.000100"));
        delete(message);
        authorized = false;

        assertThat(check(proofs(Duration.ZERO), id(questionRetractKey(answer)), Instant.now(), Set.of()))
                .isInstanceOf(Proof.Allowed.class);
    }

    @Test
    void shouldSuppressAReceiptWhoseRequestSettledAfterItsActionRan() {
        answered(ask(message()));
        String message = message();
        UUID request = ask(message);
        owner.update("UPDATE agent_action SET attempts = 1 WHERE idempotency_key = ?", receiptKey(message));
        answered(request);

        assertThat(check(proofs(Duration.ZERO), id(receiptKey(message))))
                .isEqualTo(new Proof.Refused(ProofRefusal.SUPPRESSED));
    }

    @Test
    void shouldKeepAReceiptDueAfterAnAuthorizedEdit() {
        answered(ask(message()));
        String message = message();
        UUID request = ask(message);
        admit(IngressKind.MESSAGE_EDITED, "x" + message, message, "1700000000.000200");
        assertThat(owner.queryForObject("SELECT version FROM mentor_request WHERE id = ?", Integer.class, request))
                .isEqualTo(2);

        assertThat(check(proofs(Duration.ZERO), id(receiptKey(message))))
                .isInstanceOfSatisfying(
                        Proof.Allowed.class,
                        allowed -> assertThat(allowed.render())
                                .isEqualTo(new RenderProjection.FixedText(EffectKind.RECEIPT)));
    }

    @Test
    void shouldFenceAReceiptAfterAStop() {
        answered(ask(message()));
        String message = message();
        ask(message);
        admit(IngressKind.CONTROL_STOP, "s" + message, message, "1700000000.000100");

        assertThat(check(proofs(Duration.ZERO), id(receiptKey(message))))
                .isEqualTo(new Proof.Refused(ProofRefusal.STOPPED));
    }

    @Test
    void shouldKeepTheFirstOutcomeOfAnAction() {
        ask(message());
        settle(notice(), new EffectOutcome.Delivered("1700000001.000100"));
        settle(notice(), new EffectOutcome.Refused("rate_limited"));

        assertThat(effect(noticeKey()))
                .containsEntry("outcome", "DELIVERED")
                .containsEntry("outcome_provider_ref", "1700000001.000100")
                .containsEntry("outcome_reason", null);
    }

    /**
     * The B7 done-when: question 2 arrives while the notice is due, the notice fails, and question 2 is still answered
     * before its deadline. The failed notice is re-armed while an answer waits, and the answer waits on the new one.
     */
    @Test
    void shouldReArmAFailedNoticeWhileAnAnswerWaitsSoTheSecondQuestionIsStillAnswered() {
        answered(ask(message()));
        String message = message();
        answered(ask(message), "Name the variable after its unit.");
        UUID failed = notice();
        endAction(noticeKey());
        settle(failed, new EffectOutcome.Unconfirmed());

        UUID rearmed = notice();
        assertThat(rearmed).isNotEqualTo(failed);
        assertThat(effect(noticeKey())).containsEntry("outcome", null);
        assertThat(owner.queryForObject("""
                        SELECT state = 'ADMITTED' AND next_attempt_at > clock_timestamp() + interval '30 seconds'
                          FROM agent_action WHERE workspace_id = ? AND idempotency_key = ?
                        """, Boolean.class, workspace, noticeKey()))
                .as("waiting, after the re-arm delay")
                .isTrue();
        UUID answer = id(answerKey(message));
        assertThat(check(proofs(Duration.ZERO), answer)).isEqualTo(new Proof.Refused(ProofRefusal.NOTICE_UNCONFIRMED));

        settle(rearmed, new EffectOutcome.Delivered("1700000001.000300"));

        assertThat(check(proofs(Duration.ZERO), answer)).isInstanceOf(Proof.Allowed.class);
    }

    /** The notice fails while the question is still being answered: its answer, once committed, still gets a notice. */
    @Test
    void shouldReArmAnUnconfirmedNoticeWhileItsQuestionIsStillBeingAnswered() {
        ask(message());
        UUID failed = notice();
        var action = effect(noticeKey()).get("action_id");
        String marker =
                owner.queryForObject("SELECT delivery_key FROM agent_action WHERE id = ?", String.class, action);
        claimAction(noticeKey());
        owner.update("""
                UPDATE agent_action SET state = 'UNCERTAIN', seen = 'UNKNOWN', stop_reason = 'WRITE_UNCONFIRMED',
                       payload = NULL, leased_until = NULL, ended_at = clock_timestamp()
                 WHERE workspace_id = ? AND idempotency_key = ?
                """, workspace, noticeKey());

        settle(failed, new EffectOutcome.Unconfirmed());

        assertThat(notice()).isNotEqualTo(failed);
        assertThat(effect(noticeKey())).containsEntry("outcome", null).containsEntry("action_id", action);
        assertThat(owner.queryForMap(
                        "SELECT state, wanted_revision, seen, delivery_key, payload ->> 'effectId' AS effect FROM agent_action WHERE id = ?",
                        action))
                .as("the action of the first notice carries the new one, and still knows of the unclear write")
                .containsEntry("state", "ADMITTED")
                .containsEntry("wanted_revision", 2)
                .containsEntry("seen", "UNKNOWN")
                .containsEntry("delivery_key", marker)
                .containsEntry("effect", notice().toString());
    }

    /**
     * A passing transport error used up the notice's retries while its question was still being answered. The notice is
     * re-armed, and the question's answer, committed later, posts once the new notice is delivered: no second question
     * is needed.
     */
    @Test
    void shouldReArmANoticeWhoseRetriesRanOutAndPostTheAnswerThatCommitsLater() {
        String message = message();
        UUID request = ask(message);
        UUID failed = notice();
        endAction(noticeKey());

        settle(failed, new EffectOutcome.Refused("ATTEMPTS_EXHAUSTED"));

        UUID rearmed = notice();
        assertThat(rearmed).isNotEqualTo(failed);
        answered(request, "Split the method at the loop.");
        UUID answer = id(answerKey(message));
        assertThat(check(proofs(Duration.ZERO), answer)).isEqualTo(new Proof.Refused(ProofRefusal.NOTICE_UNCONFIRMED));

        settle(rearmed, new EffectOutcome.Delivered("1700000001.000400"));

        assertThat(check(proofs(Duration.ZERO), answer)).isInstanceOf(Proof.Allowed.class);
    }

    /**
     * A notice whose write may have reached Slack ends unconfirmed and is re-armed while its question runs. An erasure
     * before the new notice runs still retracts it: the retract removes whatever the earlier notice posted under the
     * same delivery key, instead of the new notice being withdrawn as unsent.
     */
    @Test
    void shouldRetractARearmedNoticeWhenAnErasureStartsBeforeItRuns() {
        ask(message());
        UUID failed = notice();
        endAction(noticeKey());
        settle(failed, new EffectOutcome.Unconfirmed());
        UUID rearmed = notice();

        var pairs = erasure.retractForErasure(account);

        assertThat(pairs).extracting(pair -> pair.original().effectId()).contains(rearmed);
        assertThat(effect(noticeKey())).containsEntry("outcome", null);
    }

    /**
     * The re-armed notice is refused before it writes, so it proves nothing about the earlier notice's possible post.
     * An erasure still retracts it on the same route with the same delivery key.
     */
    @Test
    void shouldRetractARearmedNoticeThatWasRefusedBeforeTheErasure() {
        ask(message());
        UUID failed = notice();
        var earlier = effect(noticeKey());
        endAction(noticeKey());
        settle(failed, new EffectOutcome.Unconfirmed());
        UUID rearmed = notice();
        endAction(noticeKey());
        settle(rearmed, new EffectOutcome.Refused("READERS_UNPROVEN"));

        var pairs = erasure.retractForErasure(account);

        assertThat(pairs).extracting(pair -> pair.original().effectId()).contains(rearmed);
        assertThat(effect(noticeKey()))
                .containsEntry("id", rearmed)
                .containsEntry("outcome", "REFUSED")
                .containsEntry("route_channel_id", earlier.get("route_channel_id"));
        assertThat(effect("retract:" + rearmed))
                .containsEntry("kind", "RETRACT")
                .containsEntry("retracts_effect_id", rearmed);
    }

    /** A refusal would repeat on every retry; the next question re-arms the notice at intake with a fresh stamp. */
    @Test
    void shouldLeaveARefusedNoticeForTheNextQuestionEvenWhileAnAnswerWaits() {
        answered(ask(message()));
        UUID failed = notice();
        endAction(noticeKey());

        settle(failed, new EffectOutcome.Refused("channel_not_found"));

        assertThat(notice()).isEqualTo(failed);
        assertThat(effect(noticeKey())).containsEntry("outcome", "REFUSED");
    }

    private MentorEffectProofs proofs(Duration ahead) {
        return new MentorEffectProofs(
                effectRows,
                effects,
                attemptRows,
                actions,
                owners,
                authorization,
                bases(),
                Clock.offset(Clock.systemUTC(), ahead),
                transactions,
                meters);
    }

    private ObjectProvider<MentorEvidenceBasis> bases() {
        return new StaticListableBeanFactory(Map.of("basis", basis)).getBeanProvider(MentorEvidenceBasis.class);
    }

    private Proof check(MentorEffectProofs proofs, UUID effect) {
        return check(proofs, effect, Instant.now());
    }

    /** The adapter's observation: the asker proven in the DM, on the effect's route, at {@code at}. */
    private Proof check(MentorEffectProofs proofs, UUID effect, Instant at) {
        return check(proofs, effect, at, Set.of("U" + account));
    }

    private Proof check(MentorEffectProofs proofs, UUID effect, Instant at, Set<String> readers) {
        var row = owner.queryForMap(
                "SELECT route_fingerprint, scope_reader_epoch FROM mentor_effect WHERE id = ?", effect);
        var observed = new ProviderObservation(
                new EffectRef(effect),
                (String) Objects.requireNonNull(row.get("route_fingerprint")),
                "U" + account,
                readers,
                ((Number) Objects.requireNonNull(row.get("scope_reader_epoch"))).longValue(),
                at);
        return Objects.requireNonNull(
                new TransactionTemplate(transactions).execute(status -> proofs.check(new EffectRef(effect), observed)));
    }

    /** The outbox's end transaction for the effect's action. */
    private void settle(UUID effect, EffectOutcome outcome) {
        UUID action = Objects.requireNonNull(
                owner.queryForObject("SELECT action_id FROM mentor_effect WHERE id = ?", UUID.class, effect));
        new TransactionTemplate(transactions)
                .executeWithoutResult(status -> proofs(Duration.ZERO).settleAction(action, outcome));
    }

    /** The outbox claims the action, ends it, and only then settles the effect. */
    private void endAction(String key) {
        claimAction(key);
        owner.update("""
                UPDATE agent_action SET state = 'FAILED', stop_reason = 'REJECTED', payload = NULL, leased_until = NULL,
                       ended_at = clock_timestamp(), updated_at = clock_timestamp()
                 WHERE workspace_id = ? AND idempotency_key = ?
                """, workspace, key);
    }

    /** The outbox claims the action: from now on its write may have begun. */
    private void claimAction(String key) {
        owner.update("""
                UPDATE agent_action
                   SET state = 'EXECUTING', lease_epoch = lease_epoch + 1, attempts = attempts + 1,
                       leased_until = clock_timestamp() + interval '1 minute', updated_at = clock_timestamp()
                 WHERE workspace_id = ? AND idempotency_key = ?
                """, workspace, key);
    }

    private void answered(UUID request) {
        answered(request, "Use a guard clause.");
    }

    /** Claims the question's attempt, freezes its route and binds an observation, then commits an answer. */
    private void answered(UUID request, String text) {
        var leases = Objects.requireNonNull(new TransactionTemplate(transactions)
                .execute(status -> attempts.claim(account, WorkClass.INTERACTIVE, 1, LEASE)));
        assertThat(leases).hasSize(1);
        AttemptLease lease = leases.getFirst();
        assertThat(lease.requestId()).isEqualTo(request);
        owner.update("""
                UPDATE mentor_attempt SET route_payer = 'WORKSPACE', route_model_catalog = 'WORKSPACE', route_workspace_id = ?, route_model_id = 7,
                    route_connection_id = 9 WHERE id = ?
                """, workspace, lease.attemptId());
        owner.update("""
                UPDATE mentor_attempt SET observed_epoch = ?, observed_at = clock_timestamp(), observed_reader_epoch = 5,
                    observed_readers = ARRAY['U' || account_id] WHERE id = ?
                """, lease.leaseEpoch(), lease.attemptId());
        var committed = new TransactionTemplate(transactions)
                .execute(status -> attempts.commit(lease, new Outcome.Answered(new BasisRef(UUID.randomUUID()), text)));
        assertThat(committed)
                .isEqualTo(new CommitResult.Settled(MentorAttempt.EndReason.ANSWERED, MentorRequest.State.ANSWERED));
    }

    private UUID ask(String message) {
        var admission = admit(IngressKind.MESSAGE, "e" + message, message, "1700000000.000100");
        return Objects.requireNonNull(((Admission.Admitted) admission).request())
                .requestId();
    }

    private void delete(String message) {
        admit(IngressKind.MESSAGE_DELETED, "d" + message, message, "1700000000.000100");
    }

    private Admission admit(IngressKind kind, String event, String message, String revision) {
        Instant now = Instant.now();
        var envelope = new IngressEnvelope(
                kind,
                new ProviderEventKey(binding, event),
                new VerifiedActor("U" + account, account),
                new Binding(workspace, binding, "T" + binding),
                new Audience(Transport.SLACK, binding, "D" + binding, null),
                new MessageRef(message, revision),
                "provider-event:1",
                now,
                now);
        return Objects.requireNonNull(
                new TransactionTemplate(transactions).execute(status -> intake.admit(envelope, Producer.MENTOR)));
    }

    /** The event as the transport hands it over when its input guard kept the text from the mentor. */
    private Admission admitDiverted(IngressKind kind, String event, String message, String revision) {
        Instant now = Instant.now();
        var envelope = new IngressEnvelope(
                kind,
                new ProviderEventKey(binding, event),
                new VerifiedActor("U" + account, account),
                new Binding(workspace, binding, "T" + binding),
                new Audience(Transport.SLACK, binding, "D" + binding, null),
                new MessageRef(message, revision),
                "provider-event:1",
                now,
                now,
                true);
        return Objects.requireNonNull(
                new TransactionTemplate(transactions).execute(status -> intake.admit(envelope, Producer.MENTOR)));
    }

    private String noticeKey() {
        return MentorEffectKeys.noticeKey(account, new Binding(workspace, binding, "T" + binding), "D" + binding);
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

    private String receiptKey(String message) {
        return MentorEffectKeys.receiptKey(route(message));
    }

    private String answerKey(String message) {
        return MentorEffectKeys.terminalKey(EffectKind.ANSWER, route(message));
    }

    private static String questionRetractKey(UUID original) {
        return MentorEffectKeys.retractKey(original, RetractReason.QUESTION_DELETED);
    }

    private int retractsOf(UUID original) {
        return Objects.requireNonNull(owner.queryForObject(
                "SELECT count(*) FROM mentor_effect WHERE retracts_effect_id = ?", Integer.class, original));
    }

    private UUID notice() {
        return id(noticeKey());
    }

    private UUID id(String key) {
        return Objects.requireNonNull(owner.queryForObject(
                "SELECT id FROM mentor_effect WHERE account_id = ? AND owner_kind = 'PERSONAL' AND effect_key = ?",
                UUID.class,
                account,
                key));
    }

    private Map<String, @Nullable Object> effect(String key) {
        return owner.queryForMap(
                "SELECT * FROM mentor_effect WHERE account_id = ? AND owner_kind = 'PERSONAL' AND effect_key = ?",
                account,
                key);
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

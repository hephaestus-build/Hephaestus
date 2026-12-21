package de.tum.cit.aet.hephaestus.mentor.runtime;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.assertj.core.api.Assertions.tuple;

import de.tum.cit.aet.hephaestus.accounts.PersonalGoals;
import de.tum.cit.aet.hephaestus.accounts.auth.domain.Account;
import de.tum.cit.aet.hephaestus.accounts.auth.domain.AccountRepository;
import de.tum.cit.aet.hephaestus.accounts.auth.domain.Identity;
import de.tum.cit.aet.hephaestus.accounts.auth.domain.IdentityRepository;
import de.tum.cit.aet.hephaestus.accounts.auth.spi.AccountConversationExport;
import de.tum.cit.aet.hephaestus.accounts.auth.spi.PersonalAiScope;
import de.tum.cit.aet.hephaestus.accounts.identity.IdentityProvider;
import de.tum.cit.aet.hephaestus.accounts.identity.IdentityProviderRepository;
import de.tum.cit.aet.hephaestus.accounts.identity.spi.IdentityProviderType;
import de.tum.cit.aet.hephaestus.accounts.privacy.spi.OwnerScope;
import de.tum.cit.aet.hephaestus.accounts.privacy.spi.PersonActFixture;
import de.tum.cit.aet.hephaestus.accounts.privacy.spi.RestoredPersonalQuestionDeletions;
import de.tum.cit.aet.hephaestus.agentruns.run.personal.PersonalReadiness;
import de.tum.cit.aet.hephaestus.aimodels.catalog.DataHandlingFacts;
import de.tum.cit.aet.hephaestus.aimodels.catalog.LlmConnectionRepository;
import de.tum.cit.aet.hephaestus.aimodels.catalog.LlmDataOperator;
import de.tum.cit.aet.hephaestus.aimodels.catalog.LlmModel;
import de.tum.cit.aet.hephaestus.aimodels.catalog.LlmModelPrice;
import de.tum.cit.aet.hephaestus.aimodels.catalog.LlmModelPriceRepository;
import de.tum.cit.aet.hephaestus.aimodels.catalog.LlmModelRepository;
import de.tum.cit.aet.hephaestus.aimodels.catalog.PricingMode;
import de.tum.cit.aet.hephaestus.mentor.spi.AppQuestions;
import de.tum.cit.aet.hephaestus.mentor.spi.AppQuestions.Ask;
import de.tum.cit.aet.hephaestus.mentor.spi.PersonalModelCalls;
import de.tum.cit.aet.hephaestus.mentor.spi.ReviewModelCalls;
import de.tum.cit.aet.hephaestus.testconfig.BaseIntegrationTest;
import de.tum.cit.aet.hephaestus.testconfig.LlmCatalogTestFixtures;
import de.tum.cit.aet.hephaestus.testconfig.PostgreSQLTestContainer;
import de.tum.cit.aet.hephaestus.testconfig.ReadyExportFence;
import de.tum.cit.aet.hephaestus.workspaces.WorkspaceRepository;
import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import java.math.BigDecimal;
import java.time.Clock;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;
import java.util.concurrent.Callable;
import java.util.concurrent.Executors;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.UnaryOperator;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;
import tools.jackson.databind.ObjectMapper;

/**
 * A question outside a workspace on the database, from the ask to the stored answer: what it stores, what the model call
 * reads, what a retry, a stop and a delete do, and that the commit stores no answer that rests on words which the person
 * deleted meanwhile. The authority, the personal-model admission and the basis are the real ones; only the model is not.
 */
class PersonalQuestionsIntegrationTest extends BaseIntegrationTest {
    @Autowired
    private AppQuestions questions;

    @Autowired
    private MentorAttempts attempts;

    @Autowired
    private MentorAttemptRepository due;

    @Autowired
    private RestoredPersonalQuestionDeletions recovery;

    @Autowired
    private MentorMessageRetention retention;

    @Autowired
    private AccountRepository accounts;

    @Autowired
    private IdentityRepository identities;

    @Autowired
    private IdentityProviderRepository providers;

    @Autowired
    private OwnerScope owners;

    @Autowired
    private PersonalGoals goals;

    @Autowired
    private AccountConversationExport export;

    @Autowired
    private JdbcTemplate jdbc;

    @Autowired
    private WorkspaceRepository workspaces;

    @Autowired
    private MentorReviewIntakePass reviewIntake;

    @Autowired
    private PlatformTransactionManager transactions;

    @Autowired
    private LlmConnectionRepository connections;

    @Autowired
    private LlmModelRepository models;

    @Autowired
    private LlmModelPriceRepository prices;

    @Autowired
    private ObjectMapper mapper;

    private final JdbcTemplate tableOwner = PostgreSQLTestContainer.ownerJdbc();

    private long owner;

    @BeforeEach
    void setUp() {
        personalModel();
        owner = account();
    }

    @Test
    void shouldStoreAQuestionWithNoWorkspaceAndAnswerItInThePersonsOwnConversation() {
        goal("Write smaller pull requests");
        Ask.Asked first = asked(ask("How do I start?"));
        assertThat(answer(prompt -> "Start with one goal.")).isEqualTo(MentorRequest.State.ANSWERED);
        Ask.Asked second = asked(ask("And then?"));

        var read = new AtomicReference<String>();
        assertThat(answer(prompt -> {
                    read.set(prompt);
                    return "Then review it.";
                }))
                .isEqualTo(MentorRequest.State.ANSWERED);

        assertThat(read.get())
                .as("the call reads the goal, the question and the messages before it")
                .contains("Write smaller pull requests", "How do I start?", "Start with one goal.", "And then?");
        assertThat(tableOwner.queryForList(
                        "SELECT text FROM mentor_message WHERE account_id = ? ORDER BY seq", String.class, owner))
                .containsExactly("How do I start?", "Start with one goal.", "And then?", "Then review it.");
        assertThat(row("""
                        SELECT s.transport, s.owner_kind, s.workspace_id, s.binding_id, r.scope_authority,
                            r.scope_workspace_id
                        FROM mentor_request r JOIN mentor_source s ON s.id = r.source_id WHERE r.id = ?
                        """, second.requestId()))
                .containsEntry("transport", "APP")
                .containsEntry("owner_kind", "PERSONAL")
                .containsEntry("workspace_id", null)
                .containsEntry("binding_id", null)
                .containsEntry("scope_authority", "PERSONAL")
                .containsEntry("scope_workspace_id", null);
        assertThat(count("SELECT count(*) FROM mentor_effect WHERE account_id = ?", owner))
                .as("the app shows the request itself, so nothing is sent")
                .isZero();
        assertThat(tableOwner.queryForList(
                        "SELECT e.kind FROM mentor_attempt_basis_edge e JOIN mentor_attempt a ON a.id = e.attempt_id"
                                + " WHERE a.request_id = ?",
                        String.class,
                        second.requestId()))
                .containsExactlyInAnyOrder("GOAL", "MESSAGE", "MESSAGE", "MESSAGE");
        assertThat(first.questionId()).isNotEqualTo(second.questionId());
    }

    @Test
    void shouldReturnTheFirstQuestionForARetryAndNeverAskADeletedOneAgain() {
        UUID event = UUID.randomUUID();
        Ask.Asked first = asked(questions.ask(owner, event, "Words"));

        assertThat(questions.ask(owner, event, "Words"))
                .isEqualTo(new Ask.Asked(first.requestId(), first.questionId(), true));
        assertThat(questions.ask(owner, event, "Other words")).isEqualTo(new Ask.IdReused());
        assertThat(questions.delete(owner, first.questionId())).isTrue();

        assertThat(questions.ask(owner, event, "Words")).isEqualTo(new Ask.IdReused());
        assertThat(messages()).isZero();
        assertThat(count("SELECT count(*) FROM mentor_request WHERE account_id = ?", owner))
                .isOne();
        assertThat(due.questionsDue(100)).doesNotContain(owner);
    }

    @Test
    void shouldReturnAStoredQuestionForARetryWhateverThePersonMayAskNow() {
        UUID event = UUID.randomUUID();
        Ask.Asked first = asked(questions.ask(owner, event, "Words"));
        unconfirm(owner);

        assertThat(questions.ask(owner, event, "Words"))
                .isEqualTo(new Ask.Asked(first.requestId(), first.questionId(), true));
    }

    @Test
    void shouldStoreOneQuestionForTwoAsksAtOnce() throws Exception {
        UUID event = UUID.randomUUID();
        try (var threads = Executors.newVirtualThreadPerTaskExecutor()) {
            var both = threads.invokeAll(List.<Callable<Ask>>of(
                    () -> questions.ask(owner, event, "Words"), () -> questions.ask(owner, event, "Words")));

            Ask.Asked one = asked(both.getFirst().get());
            Ask.Asked other = asked(both.getLast().get());
            assertThat(one.questionId()).isEqualTo(other.questionId());
            assertThat(List.of(one.replayed(), other.replayed())).containsExactlyInAnyOrder(true, false);
        }
        assertThat(messages()).isOne();
    }

    @Test
    void shouldLetOnlyAFewQuestionsWaitAtOnce() {
        Ask.Asked first = asked(ask("1"));
        for (int question = 2; question <= AppQuestions.MAX_WAITING; question++) {
            var _ = asked(ask(String.valueOf(question)));
        }

        assertThat(ask("One too many")).isEqualTo(new Ask.TooManyWaiting());
        assertThat(messages()).isEqualTo(AppQuestions.MAX_WAITING);

        assertThat(questions.stop(owner, first.questionId())).isTrue();
        var _ = asked(ask("Now it fits"));
    }

    @Test
    void shouldStoreNothingWhenThePersonMayNotAsk() {
        unconfirm(owner);

        assertThat(ask("Words")).isEqualTo(new Ask.NotReady(PersonalReadiness.CONFIRM_SCOPE));

        assertThat(count("SELECT count(*) FROM mentor_source WHERE account_id = ?", owner))
                .isZero();
        assertThat(count("SELECT count(*) FROM mentor_owner WHERE account_id = ?", owner))
                .isZero();
    }

    @Test
    void shouldStoreNoAnswerWhenThePersonWithdrawsTheConfirmationDuringTheCall() {
        Ask.Asked asked = asked(ask("Words"));

        assertThat(answer(prompt -> {
                    unconfirm(owner);
                    return "Too late";
                }))
                .isEqualTo(MentorRequest.State.FAILED);

        assertThat(endReason(asked)).isEqualTo("CONSENT_CHANGED");
        assertThat(messages()).as("only the question").isOne();
    }

    @Test
    void shouldCallNoModelForAQuestionWhosePersonWithdrewTheConfirmationBeforeTheClaim() {
        Ask.Asked asked = asked(ask("Words"));
        unconfirm(owner);

        assertThat(answer(prompt -> {
                    throw new AssertionError("The model was called");
                }))
                .isEqualTo(MentorRequest.State.FAILED);

        assertThat(endReason(asked)).isEqualTo("NOT_ADMITTED");
    }

    @Test
    void shouldReadNothingOfAnotherPersonOrOfAWorkspace() {
        long other = account();
        goalOf(other, "Foreign goal");
        var _ = asked(questions.ask(other, UUID.randomUUID(), "Foreign question"));
        inWorkspace("Workspace question");
        goal("Own goal");
        var _ = asked(ask("Own question"));

        var read = new AtomicReference<String>();
        assertThat(answer(prompt -> {
                    read.set(prompt);
                    return "An answer";
                }))
                .isEqualTo(MentorRequest.State.ANSWERED);

        assertThat(read.get())
                .contains("Own goal", "Own question")
                .doesNotContain("Foreign goal", "Foreign question", "Workspace question");
        assertThat(mapper.readTree(read.get()).findValuesAsString("text"))
                .containsExactlyInAnyOrder("Own goal", "Own question");
    }

    @Test
    void shouldReadTheAnswerToAnEarlierQuestionAlsoWhenItCameAfterThisOne() {
        var _ = asked(ask("First"));
        var _ = asked(ask("Second"));
        answer(prompt -> "The first answer");

        var read = new AtomicReference<String>();
        answer(prompt -> {
            read.set(prompt);
            return "The second answer";
        });

        assertThat(read.get()).contains("Second", "First", "The first answer");
    }

    @Test
    void shouldAnswerAfterAPassingRefusalFromWhatItReadsThen() {
        Ask.Asked earlier = asked(ask("My secret plan"));
        answer(prompt -> "Noted.");
        Ask.Asked asked = asked(ask("How do I start?"));
        assertThat(run((credential, deadline, prompt, lean) -> new ReviewModelCalls.Answer.Refused("CAPACITY", false)))
                .isNull();
        assertThat(questions.delete(owner, earlier.questionId())).isTrue();
        tableOwner.update(
                "UPDATE mentor_attempt SET leased_until = now() - interval '1 second' WHERE request_id = ?",
                asked.requestId());

        var read = new AtomicReference<String>();
        assertThat(answer(prompt -> {
                    read.set(prompt);
                    return "Start small.";
                }))
                .as("the deleted message is no longer part of what the answer rests on")
                .isEqualTo(MentorRequest.State.ANSWERED);
        assertThat(read.get()).doesNotContain("My secret plan", "Noted.");
    }

    @Test
    void shouldNotSendTheWordsOfAForgottenGoalAgainInAnEarlierAnswer() {
        goals.save(PersonActFixture.self(owner), 0, "Stop panicking");
        var _ = asked(ask("What is my goal?"));
        answer(prompt -> "Your goal: Stop panicking");
        var _ = asked(ask("And why?"));
        answer(prompt -> "It helps.");
        goals.forget(
                PersonActFixture.self(owner),
                goals.read(PersonActFixture.self(owner)).revision());
        var _ = asked(ask("And then?"));

        var read = new AtomicReference<String>();
        answer(prompt -> {
            read.set(prompt);
            return "Then rest.";
        });

        assertThat(read.get()).contains("What is my goal?", "And why?").doesNotContain("Stop panicking", "It helps.");
        assertThat(messages()).as("the person still sees every answer").isEqualTo(6);
    }

    @Test
    void shouldDeleteTheLaterAnswersThatReadADeletedQuestionAlsoAfterARestore() {
        Ask.Asked deleted = asked(ask("My secret plan"));
        answer(prompt -> "Noted: your secret plan");
        var _ = asked(ask("What was my plan?"));
        answer(prompt -> "Your secret plan");
        var _ = asked(ask("And then?"));
        answer(prompt -> "Follow the secret plan");
        List<@Nullable String> stored = stored();

        assertThat(questions.delete(owner, deleted.questionId())).isTrue();
        assertThat(words()).containsExactly("What was my plan?", "And then?");

        tableOwner.update("DELETE FROM mentor_message WHERE account_id = ?", owner);
        restore(stored);
        tableOwner.update("UPDATE mentor_source SET state = 'LIVE' WHERE account_id = ?", owner);
        assertThat(recovery.deleteAgain(owner, List.of(deleted.requestId()))).isTrue();
        assertThat(words()).containsExactly("What was my plan?", "And then?");
    }

    /** The backup is from before the delete: the question is still open, and its account was blocked then. */
    @Test
    void shouldDeleteAnOpenQuestionOfABlockedAccountAgainAfterARestore() {
        Ask.Asked deleted = asked(ask("Take this back"));
        jdbc.update("UPDATE account SET status = 'BLOCKED' WHERE id = ?", owner);

        assertThat(recovery.deleteAgain(owner, List.of(deleted.requestId()))).isTrue();

        assertThat(messages()).isZero();
        assertThat(row("""
                        SELECT s.state AS source, r.state AS request, a.state AS attempt FROM mentor_request r
                        JOIN mentor_source s ON s.id = r.source_id JOIN mentor_attempt a ON a.request_id = r.id
                        WHERE r.id = ?
                        """, deleted.requestId()))
                .containsEntry("source", "DELETED")
                .containsEntry("request", "STOPPED")
                .containsEntry("attempt", "ENDED");
    }

    @Test
    void shouldAnswerTheNextQuestionAtOnceAfterTwoStops() {
        for (int stopped = 0; stopped < MentorAttempts.OWNER_LEASES; stopped++) {
            Ask.Asked asked = asked(ask("Never mind"));
            assertThat(claimed(1)).containsExactly(asked.requestId());
            assertThat(questions.stop(owner, asked.questionId())).isTrue();
        }
        Ask.Asked next = asked(ask("This one"));

        assertThat(due.questionsDue(100)).contains(owner);
        assertThat(claimed(1)).containsExactly(next.requestId());
    }

    @Test
    void shouldKeepAnAnsweredQuestionAnsweredWhenItsPersonStopsItLate() {
        Ask.Asked asked = asked(ask("Words"));
        answer(prompt -> "An answer");

        assertThat(questions.stop(owner, asked.questionId())).isTrue();

        assertThat(row("SELECT state, end_reason FROM mentor_request WHERE id = ?", asked.requestId()))
                .containsEntry("state", "ANSWERED")
                .containsEntry("end_reason", null);
        assertThat(messages()).isEqualTo(2);
    }

    @Test
    void shouldExportThePersonsMessagesAndExpireAReadyExportWhenOneIsEditedOrDeleted() {
        Ask.Asked asked = asked(ask("My question"));
        answer(prompt -> "An answer");

        var exported = Objects.requireNonNull(new TransactionTemplate(transactions).execute(status -> {
            owners.ofJob(owner);
            return export.messages(owner);
        }));
        assertThat(exported)
                .extracting(
                        AccountConversationExport.Message::workspace,
                        AccountConversationExport.Message::surface,
                        AccountConversationExport.Message::author,
                        AccountConversationExport.Message::text)
                .containsExactly(tuple(null, "APP", "USER", "My question"), tuple(null, "APP", "ANSWER", "An answer"));

        long beforeTheEdit = readyExport();
        assertThat(tableOwner.update(
                        "UPDATE mentor_message SET text = 'Other words' WHERE account_id = ? AND kind = 'QUESTION'",
                        owner))
                .isOne();
        assertExpired(beforeTheEdit);

        long beforeTheDeletion = readyExport();
        assertThat(questions.delete(owner, asked.questionId())).isTrue();
        assertExpired(beforeTheDeletion);
    }

    private long readyExport() {
        return Objects.requireNonNull(
                tableOwner.queryForObject(ReadyExportFence.CTE + """
                        INSERT INTO account_export(account_id, status, expires_at, payload)
                        SELECT ?, 'READY', now() + interval '1 day', ? FROM fence RETURNING id
                        """, Long.class, owner, owner, new byte[] {1}));
    }

    private void assertExpired(long export) {
        assertThat(row("SELECT status, payload FROM account_export WHERE id = ?", export))
                .containsEntry("status", "EXPIRED")
                .containsEntry("payload", null);
    }

    @Test
    void shouldStoreNoAnswerThatRestsOnAMessageDeletedDuringTheCall() {
        Ask.Asked earlier = asked(ask("My secret plan"));
        answer(prompt -> "Noted.");
        Ask.Asked asked = asked(ask("What was my plan?"));

        assertThat(answer(prompt -> {
                    assertThat(questions.delete(owner, earlier.questionId())).isTrue();
                    return "Your secret plan";
                }))
                .isEqualTo(MentorRequest.State.FAILED);

        assertThat(endReason(asked)).isEqualTo("BASIS_CHANGED");
        assertThat(tableOwner.queryForList("SELECT text FROM mentor_message WHERE account_id = ?", String.class, owner))
                .containsExactly("What was my plan?");
    }

    @Test
    void shouldStoreNoAnswerThatRestsOnAGoalForgottenDuringTheCallButKeepOneAfterAnEdit() {
        goal("Learn testing");
        Ask.Asked asked = asked(ask("What is my goal?"));
        assertThat(answer(prompt -> {
                    tableOwner.update(
                            "UPDATE personal_goal SET words = NULL, revision = 2 WHERE account_id = ?", owner);
                    return "Learn testing";
                }))
                .isEqualTo(MentorRequest.State.FAILED);
        assertThat(endReason(asked)).isEqualTo("BASIS_CHANGED");

        goal("Learn testing");
        var _ = asked(ask("What is my goal now?"));
        assertThat(answer(prompt -> {
                    tableOwner.update("UPDATE personal_goal SET words = 'Test first' WHERE account_id = ?", owner);
                    return "Learn testing";
                }))
                .isEqualTo(MentorRequest.State.ANSWERED);
    }

    @Test
    void shouldStopAQuestionAndStoreNoAnswerForIt() {
        Ask.Asked asked = asked(ask("Words"));

        assertThat(answer(prompt -> {
                    assertThat(questions.stop(owner, asked.questionId())).isTrue();
                    return "Too late";
                }))
                .as("the lease was lost, so nothing was committed")
                .isNull();

        assertThat(row("SELECT state, end_reason FROM mentor_request WHERE id = ?", asked.requestId()))
                .containsEntry("state", "STOPPED")
                .containsEntry("end_reason", "STOPPED");
        assertThat(messages()).isOne();
        assertThat(row("SELECT state, end_reason FROM mentor_attempt WHERE request_id = ?", asked.requestId()))
                .as("the lease is free at once")
                .containsEntry("state", "ENDED")
                .containsEntry("end_reason", "FENCED");
        assertThat(questions.stop(account(), asked.questionId()))
                .as("another person")
                .isFalse();
    }

    @Test
    void shouldDeleteOnlyThePersonsOwnQuestionsAndDeleteThemAgainAfterARestore() {
        Ask.Asked deleted = asked(ask("Take this back"));
        answer(prompt -> "An answer");
        long other = account();
        assertThat(questions.delete(other, deleted.questionId())).isFalse();
        List<@Nullable String> stored = stored();

        assertThat(questions.deleteConversation(owner)).isTrue();
        assertThat(messages()).isZero();
        assertThat(questions.deleteConversation(owner)).as("nothing is left").isFalse();
        String refs = Objects.requireNonNull(tableOwner.queryForObject(
                "SELECT refs::text FROM privacy_journal WHERE kind = 'PERSONAL_QUESTIONS_DELETED'"
                        + " AND refs ->> 'accountId' = ?",
                String.class,
                Long.toString(owner)));
        assertThat(refs).contains(deleted.requestId().toString()).doesNotContain("Take this back");

        // The restore brings the rows back; the person asks again after it.
        restore(stored);
        var _ = asked(ask("A later question"));

        assertThat(recovery.deleteAgain(owner, List.of(deleted.requestId()))).isTrue();
        assertThat(recovery.deleteAgain(owner, List.of(deleted.requestId())))
                .as("a second replay changes nothing")
                .isFalse();
        assertThat(tableOwner.queryForList("SELECT text FROM mentor_message WHERE account_id = ?", String.class, owner))
                .containsExactly("A later question");
    }

    @Test
    void shouldListAnAccountOnlyWhileItsQuestionCanBeTakenOrMustEnd() {
        assertThat(due.questionsDue(100)).doesNotContain(owner);
        Ask.Asked asked = asked(ask("Words"));
        assertThat(due.questionsDue(100)).contains(owner);

        var leases = attempts.claim(
                owner,
                MentorRequest.Kind.MESSAGE,
                MentorAttempt.WorkClass.INTERACTIVE,
                1,
                PersonalQuestionStarts.LEASE);
        assertThat(leases).hasSize(1);
        assertThat(due.questionsDue(100)).as("a running question").doesNotContain(owner);

        tableOwner.update(
                "UPDATE mentor_attempt SET leased_until = now() - interval '1 second', deadline = now() - interval"
                        + " '1 second' WHERE request_id = ?",
                asked.requestId());
        assertThat(due.questionsDue(100)).as("an overdue question").contains(owner);
        assertThat(attempts.control(owner, MentorRequest.Kind.MESSAGE, 10)).isOne();
        assertThat(endReason(asked)).isEqualTo("TIMED_OUT");
        assertThat(due.questionsDue(100)).doesNotContain(owner);
    }

    @Test
    void shouldListAQuestionWhileTheAccountsReviewsHoldLeases() {
        var author = MentorReviewFixture.member(tableOwner, workspaces, accounts, identities, providers);
        owner = author.account();
        jdbc.update(
                "UPDATE account SET ai_personal_scope_at = now(), ai_personal_scope_version = ? WHERE id = ?",
                PersonalAiScope.TEXT_VERSION,
                owner);
        var _ = author.event(author.sealed("MENTOR"), "now()");
        var _ = author.event(author.sealed("MENTOR"), "now()");
        assertThat(reviewIntake.admit(owner, 20)).isEqualTo(2);
        // Both reviews run: a review holds none of the room that the person's own questions share.
        tableOwner.update("""
                UPDATE mentor_attempt SET state = 'LEASED', lease_epoch = 1, lease_token = gen_random_uuid(),
                    claims = 1, leased_until = clock_timestamp() + interval '2 minutes'
                WHERE account_id = ?
                """, owner);

        var _ = asked(ask("Words"));

        assertThat(due.questionsDue(100)).contains(owner);
        assertThat(claimQuestion()).hasSize(1);
    }

    @Test
    void shouldClaimNoSlackQuestionForAnAccountThatAskedOutsideAWorkspace() {
        Ask.Asked asked = asked(ask("Words"));
        tableOwner.update("UPDATE mentor_request SET audience_transport = 'SLACK' WHERE id = ?", asked.requestId());

        assertThat(claimQuestion()).as("a Slack question is not this runner's").isEmpty();
    }

    @Test
    void shouldAnswerTheQuestionsOfOnePlaceInTheirOrder() {
        Ask.Asked first = asked(ask("How do I start?"));
        Ask.Asked second = asked(ask("And then?"));

        assertThat(claimed(2)).containsExactly(first.requestId());
        assertThat(claimed(2)).as("the first question still runs").isEmpty();
        assertThat(due.questionsDue(100)).doesNotContain(owner);

        assertThat(questions.stop(owner, first.questionId())).isTrue();
        assertThat(due.questionsDue(100)).contains(owner);
        assertThat(claimed(2)).containsExactly(second.requestId());
    }

    @Test
    void shouldDeleteAQuestionWithItsAnswerBeforeTheirLimitAndKeepYoungerOnes() {
        Ask.Asked old = asked(ask("Old"));
        answer(prompt -> "An old answer");
        Ask.Asked young = asked(ask("Young"));
        ageTo(old, "399 days 1 hour");
        ageTo(young, "398 days");

        retention.sweepNow();

        assertThat(tableOwner.queryForList("SELECT text FROM mentor_message WHERE account_id = ?", String.class, owner))
                .containsExactly("Young");
    }

    private List<@Nullable String> words() {
        return tableOwner.queryForList(
                "SELECT text FROM mentor_message WHERE account_id = ? ORDER BY seq", String.class, owner);
    }

    private List<@Nullable String> stored() {
        return tableOwner.queryForList(
                "SELECT to_jsonb(m)::text FROM mentor_message m WHERE account_id = ? ORDER BY seq",
                String.class,
                owner);
    }

    private void restore(List<@Nullable String> stored) {
        for (String message : stored)
            tableOwner.update(
                    "INSERT INTO mentor_message SELECT * FROM jsonb_populate_record(NULL::mentor_message, ?::jsonb)",
                    message);
    }

    /** A question of the person in their place of a workspace. */
    private void inWorkspace(String text) {
        UUID place = UUID.randomUUID();
        UUID source = UUID.randomUUID();
        UUID request = UUID.randomUUID();
        tableOwner.update(
                "INSERT INTO mentor_owner(account_id, created_at) VALUES (?, now()) ON CONFLICT DO NOTHING", owner);
        tableOwner.update(
                "INSERT INTO mentor_place(id, account_id, kind, workspace_id, created_at) VALUES (?, ?, 'APP', 1, now())",
                place,
                owner);
        tableOwner.update("""
                INSERT INTO mentor_source(id, account_id, workspace_id, container_id, native_message_id, producer,
                    revision, state, transport)
                VALUES (?, ?, 1, ?, ?, 'MENTOR', '1', 'LIVE', 'APP')
                """, source, owner, place.toString(), source.toString());
        tableOwner.update("""
                INSERT INTO mentor_request(id, account_id, source_id, version, state, audience_transport,
                    audience_container_id, scope_account_generation, scope_reader_epoch, scope_consent_epoch,
                    scope_authority, opened_at, deadline, settled_at, admitted_revision, admitted_source_ref,
                    delivery_generation)
                VALUES (?, ?, ?, 1, 'ANSWERED', 'APP', ?, 1, 0, 0, 'PERSONAL', now(), now() + interval '1 hour', now(),
                    '1', 'app-message:1', 0)
                """, request, owner, source, place.toString());
        tableOwner.update("""
                INSERT INTO mentor_message(id, account_id, place_id, kind, native_id, request_id, seq, text, created_at)
                VALUES (gen_random_uuid(), ?, ?, 'QUESTION', ?, ?, 1, ?, now())
                """, owner, place, request.toString(), request, text);
    }

    /** Moves the question alone, so its answer is younger. */
    private void ageTo(Ask.Asked asked, String age) {
        tableOwner.update(
                "UPDATE mentor_message SET created_at = now() - CAST(? AS interval) WHERE id = ?",
                age,
                asked.questionId());
    }

    /** The requests that one claim of the account's questions leases. */
    private List<UUID> claimed(int limit) {
        return attempts
                .claim(
                        owner,
                        MentorRequest.Kind.MESSAGE,
                        MentorAttempt.WorkClass.INTERACTIVE,
                        limit,
                        PersonalQuestionStarts.LEASE)
                .stream()
                .map(AttemptLease::requestId)
                .toList();
    }

    @Test
    void shouldShowAQuestionOnlyToItsOwnPersonAndAllowNoOtherSourceWithoutAWorkspace() {
        Ask.Asked asked = asked(ask("Mine"));
        long other = account();

        assertThat(visibleTo(other, asked)).isZero();
        assertThat(visibleTo(owner, asked)).isOne();
        assertThatThrownBy(() -> tableOwner.update("""
                        INSERT INTO mentor_source(id, account_id, binding_id, workspace_id, container_id,
                            native_message_id, producer, revision, state, transport)
                        VALUES (gen_random_uuid(), ?, 7, NULL, 'D1', ?, 'MENTOR', '1', 'LIVE', 'SLACK')
                        """, owner, UUID.randomUUID().toString()))
                .isInstanceOf(DataIntegrityViolationException.class)
                .hasMessageContaining("ck_mentor_source_workspace");
    }

    /** Runs the account's next question with a model that answers as {@code model} says; null when it lost its lease. */
    private MentorRequest.@Nullable State answer(UnaryOperator<String> model) {
        return run((credential, deadline, prompt, lean) -> new ReviewModelCalls.Answer.Called(
                mapper.writeValueAsString(Map.of("text", model.apply(prompt.input()))), "test-model"));
    }

    private MentorRequest.@Nullable State run(PersonalModelCalls calls) {
        var handler =
                new PersonalQuestionHandler(attempts, calls, mapper, Clock.systemUTC(), new SimpleMeterRegistry());
        var leases = attempts.claim(
                owner,
                MentorRequest.Kind.MESSAGE,
                MentorAttempt.WorkClass.INTERACTIVE,
                1,
                PersonalQuestionStarts.LEASE);
        assertThat(leases).hasSize(1);
        return handler.run(leases.getFirst()) instanceof CommitResult.Settled settled ? settled.request() : null;
    }

    private List<AttemptLease> claimQuestion() {
        return attempts.claim(
                owner,
                MentorRequest.Kind.MESSAGE,
                MentorAttempt.WorkClass.INTERACTIVE,
                1,
                PersonalQuestionStarts.LEASE);
    }

    private Ask ask(String text) {
        return questions.ask(owner, UUID.randomUUID(), text);
    }

    private static Ask.Asked asked(Ask ask) {
        assertThat(ask).isInstanceOf(Ask.Asked.class);
        return (Ask.Asked) ask;
    }

    private void goal(String words) {
        goalOf(owner, words);
    }

    private void goalOf(long account, String words) {
        tableOwner.update("""
                INSERT INTO personal_goal(account_id, goal_id, words, revision) VALUES (?, gen_random_uuid(), ?, 1)
                ON CONFLICT (account_id) DO UPDATE SET goal_id = EXCLUDED.goal_id, words = EXCLUDED.words
                """, account, words);
    }

    private int messages() {
        return count("SELECT count(*) FROM mentor_message WHERE account_id = ?", owner);
    }

    private @Nullable String endReason(Ask.Asked asked) {
        return tableOwner.queryForObject(
                "SELECT end_reason FROM mentor_request WHERE id = ?", String.class, asked.requestId());
    }

    /** Through the application role, so row-level security applies to the account that the transaction binds. */
    private int visibleTo(long account, Ask.Asked asked) {
        return Objects.requireNonNull(new TransactionTemplate(transactions).execute(status -> {
            owners.ofJob(account);
            return jdbc.queryForObject(
                    "SELECT count(*) FROM mentor_message WHERE id = ?", Integer.class, asked.questionId());
        }));
    }

    private Map<String, @Nullable Object> row(String sql, Object... args) {
        return tableOwner.queryForMap(sql, args);
    }

    /** Every row, past row-level security. */
    private int count(String sql, Object... args) {
        return Objects.requireNonNull(tableOwner.queryForObject(sql, Integer.class, args));
    }

    /** The person-data write fence admits an account with a linked identity only. */
    private long linked(Account account) {
        Account saved = accounts.saveAndFlush(account);
        IdentityProvider slack = providers
                .findByTypeAndServerUrl(IdentityProviderType.SLACK, "https://slack.com")
                .orElseGet(() -> providers.save(new IdentityProvider(IdentityProviderType.SLACK, "https://slack.com")));
        Identity identity = new Identity();
        identity.setAccount(saved);
        identity.setProviderId(Objects.requireNonNull(slack.getId()));
        identity.setProviderUserKey("asker-" + saved.getId());
        identities.saveAndFlush(identity);
        return Objects.requireNonNull(saved.getId());
    }

    /** An active account that chose cloud AI and confirmed it for their own use. */
    private long account() {
        long account = linked(new Account("Asker"));
        jdbc.update(
                "UPDATE account SET status = 'ACTIVE', ai_choice = 'CLOUD', ai_choice_at = now(),"
                        + " ai_personal_scope_at = now(), ai_personal_scope_version = "
                        + PersonalAiScope.TEXT_VERSION + " WHERE id = ?",
                account);
        return account;
    }

    /** The person's choice stays, but no longer covers their own use. */
    private void unconfirm(long account) {
        jdbc.update("UPDATE account SET ai_personal_scope_at = NULL WHERE id = ?", account);
    }

    /** The instance's cloud personal model, priced, with both personal caps set. */
    private void personalModel() {
        var connection = connections.save(LlmCatalogTestFixtures.connection("ask-" + System.nanoTime()));
        LlmModel model = LlmCatalogTestFixtures.model(connection, "ask-" + System.nanoTime(), "ask-test");
        model.setDataHandling(DataHandlingFacts.of(LlmDataOperator.PROVIDER, null));
        model.setContextWindow(100_000);
        model.setMaxOutputTokens(4_000);
        model = models.save(model);
        LlmModelPrice price = new LlmModelPrice();
        price.setModel(model);
        price.setPricingMode(PricingMode.PRICED);
        price.setPer1mInputUsd(BigDecimal.ONE);
        price.setPer1mOutputUsd(BigDecimal.ONE);
        price.setPer1mCacheReadUsd(BigDecimal.ONE);
        price.setPer1mCacheWriteUsd(BigDecimal.ONE);
        price.setEffectiveFrom(Instant.now());
        prices.save(price);
        jdbc.update(
                "INSERT INTO personal_model_assignment(tier, llm_model_id, changed_at) VALUES ('CLOUD', ?, now())"
                        + " ON CONFLICT (tier) DO UPDATE SET llm_model_id = EXCLUDED.llm_model_id,"
                        + " changed_at = EXCLUDED.changed_at",
                model.getId());
        // The test cleanup truncates the seeded singleton, so the test writes the whole row.
        jdbc.update("INSERT INTO instance_llm_settings (id, allow_workspace_connections, personal_monthly_budget_usd,"
                + " personal_account_monthly_budget_usd) VALUES (1, true, 100, 5) ON CONFLICT (id) DO UPDATE SET"
                + " personal_monthly_budget_usd = 100, personal_account_monthly_budget_usd = 5");
    }
}

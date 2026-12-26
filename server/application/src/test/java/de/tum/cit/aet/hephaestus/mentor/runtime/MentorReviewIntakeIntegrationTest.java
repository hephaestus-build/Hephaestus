package de.tum.cit.aet.hephaestus.mentor.runtime;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;

import de.tum.cit.aet.hephaestus.accounts.auth.domain.AccountRepository;
import de.tum.cit.aet.hephaestus.accounts.auth.domain.IdentityRepository;
import de.tum.cit.aet.hephaestus.accounts.identity.IdentityProviderRepository;
import de.tum.cit.aet.hephaestus.accounts.privacy.spi.OwnerScope;
import de.tum.cit.aet.hephaestus.mentor.feedback.metrics.FeedbackMetrics;
import de.tum.cit.aet.hephaestus.mentor.runtime.MentorReviewFixture.Sealed;
import de.tum.cit.aet.hephaestus.reviews.handler.FeedbackProducerSelection;
import de.tum.cit.aet.hephaestus.reviews.spi.ReviewEnded;
import de.tum.cit.aet.hephaestus.reviews.spi.ReviewStatus;
import de.tum.cit.aet.hephaestus.testconfig.BaseIntegrationTest;
import de.tum.cit.aet.hephaestus.testconfig.PostgreSQLTestContainer;
import de.tum.cit.aet.hephaestus.workspaces.PersonalSpaceFixtures;
import de.tum.cit.aet.hephaestus.workspaces.WorkspaceRepository;
import io.micrometer.core.instrument.MeterRegistry;
import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import java.sql.Timestamp;
import java.time.Duration;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.TreeSet;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import org.awaitility.Awaitility;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DataSourceTransactionManager;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * The review intake turns a person's sealed review into one mentor request with one queued background attempt, or
 * records why it opened none; the control pass ends a review request that ran out of time or claims (RV3 § 3, rows
 * V1–V3, V7, V8, V11, V12, V31 and V69, personal scope).
 */
class MentorReviewIntakeIntegrationTest extends BaseIntegrationTest {
    private static final int LIMIT = 20;

    @Autowired
    private MentorReviewIntakePass intake;

    @Autowired
    private MentorAttempts attempts;

    @Autowired
    private MentorAttemptRepository attemptRows;

    @Autowired
    private OwnerScope owners;

    @Autowired
    private PlatformTransactionManager transactions;

    /** No team: the team pass would end other tests' team rows in the shared database. */
    private final MentorTeamAttempts teamAttempts = mock(MentorTeamAttempts.class);

    @Autowired
    private MentorWorkPlaceAttempts placeAttempts;

    @Autowired
    private ReviewEnded reviewEnded;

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

    @Autowired
    private MeterRegistry registry;

    private MentorReviewFixture seeds;
    private long account;
    private long workspace;

    @BeforeEach
    void setUp() {
        seeds = MentorReviewFixture.member(owner, workspaces, accounts, identities, providers);
        account = seeds.account();
        workspace = seeds.workspace();
    }

    /** V1: the event opens request v1 of its review with one queued background attempt, due by the seal plus 24 h. */
    @Test
    void shouldOpenOneReviewRequestWithOneQueuedBackgroundAttemptForAPendingEvent() {
        UUID event = seeds.event(seeds.sealed("MENTOR"), "now()");

        assertThat(intake.admit(account, LIMIT)).isOne();

        var opened = row("mentor_event", event);
        assertThat(opened).containsEntry("disposition", "OPENED").containsEntry("reason", null);
        UUID request = (UUID) Objects.requireNonNull(opened.get("request_id"));
        assertThat(row("mentor_request", request))
                .containsEntry("kind", "REVIEW")
                .containsEntry("event_id", event)
                .containsEntry("version", 1)
                .containsEntry("state", "OPEN")
                .containsEntry("owner_kind", "PERSONAL")
                .containsEntry("account_id", account)
                .containsEntry("work_outcome", null);
        assertThat(owner.queryForObject(
                        "SELECT r.deadline = e.occurred_at + interval '24 hours' FROM mentor_request r"
                                + " JOIN mentor_event e ON e.id = r.event_id WHERE r.id = ?",
                        Boolean.class,
                        request))
                .isTrue();
        assertThat(owner.queryForList(
                        "SELECT a.work_class || ' ' || a.state || ' ' || a.claims || ' ' || (a.deadline = r.deadline)"
                                + " FROM mentor_attempt a JOIN mentor_request r ON r.id = a.request_id"
                                + " WHERE a.request_id = ?",
                        String.class,
                        request))
                .containsExactly("BACKGROUND QUEUED 0 true");
        assertThat(owner.queryForObject("SELECT count(*) FROM mentor_owner WHERE account_id = ?", Long.class, account))
                .isOne();
    }

    /** V2: a pass that replays after the first one committed finds the event opened and writes nothing. */
    @Test
    void shouldWriteNothingWhenAPassReplaysAnOpenedEvent() {
        Sealed review = seeds.sealed("MENTOR");
        seeds.event(review, "now()");
        assertThat(intake.admit(account, LIMIT)).isOne();

        assertThat(intake.admit(account, LIMIT)).isZero();

        assertThat(requests(review)).hasSize(1);
        assertThat(attemptCount(review)).isOne();
    }

    /**
     * V2: a second pass never waits for the first; it skips the held owner row or the held event, and writes nothing. A
     * workspace purge that holds the review is skipped too: the purge then deletes the event by cascade, so a pass that
     * waited for the review at its request's key check while holding the event would deadlock with it.
     */
    @ParameterizedTest
    @ValueSource(strings = {"mentor_owner", "mentor_event", "review"})
    void shouldSkipWithoutWaitingWhileAnotherPassOrAPurgeHoldsItsRow(String held) throws Exception {
        Sealed review = seeds.sealed("MENTOR");
        UUID event = seeds.event(review, "now()");
        // The owner row exists from the first pass of any of the account's reviews.
        owner.update(
                "INSERT INTO mentor_owner(account_id, created_at) VALUES (?, now()) ON CONFLICT DO NOTHING", account);
        var locked = new CountDownLatch(1);
        var release = new CountDownLatch(1);
        var other = CompletableFuture.runAsync(() -> ownerTransaction().executeWithoutResult(status -> {
            if (held.equals("review")) {
                owner.queryForList("SELECT 1 FROM review WHERE id = ? FOR UPDATE", Integer.class, review.review());
            } else {
                owner.queryForList(
                        "SELECT 1 FROM " + held + " WHERE account_id = ? FOR UPDATE", Integer.class, account);
            }
            locked.countDown();
            await(release);
        }));
        locked.await();

        try {
            assertThat(CompletableFuture.supplyAsync(() -> intake.admit(account, LIMIT))
                            .get(30, TimeUnit.SECONDS))
                    .isZero();
            assertThat(row("mentor_event", event)).containsEntry("disposition", "PENDING");
            assertThat(requests(review)).isEmpty();
        } finally {
            release.countDown();
            other.join();
        }

        assertThat(intake.admit(account, LIMIT)).isOne();
        assertThat(requests(review)).hasSize(1);
    }

    /**
     * Follow-ups 5 and 11: an event that can open no request, past its deadline or of an author that the write fence
     * refuses, still ends the review's feedback records. A deletion that holds the review takes those records with it,
     * so the pass leaves the event to the next one instead of waiting.
     */
    @ParameterizedTest
    @ValueSource(strings = {"expired", "refused"})
    void shouldLeaveAnEventThatCanOpenNoRequestToTheNextPassWhileItsReviewIsHeld(String why) throws Exception {
        Sealed review = seeds.sealed("MENTOR");
        UUID event = seeds.event(review, why.equals("expired") ? "now() - interval '25 hours'" : "now()");
        if (why.equals("refused")) owner.update("UPDATE account SET status = 'BLOCKED' WHERE id = ?", account);
        var locked = new CountDownLatch(1);
        var release = new CountDownLatch(1);
        var deletion = CompletableFuture.runAsync(() -> ownerTransaction().executeWithoutResult(status -> {
            owner.queryForList("SELECT 1 FROM review WHERE id = ? FOR UPDATE", Integer.class, review.review());
            locked.countDown();
            await(release);
        }));
        locked.await();

        try {
            assertThat(CompletableFuture.supplyAsync(() -> intake.admit(account, LIMIT))
                            .get(30, TimeUnit.SECONDS))
                    .isZero();
            assertThat(row("mentor_event", event)).containsEntry("disposition", "PENDING");
            assertThat(records(review)).isEmpty();
        } finally {
            release.countDown();
            deletion.join();
        }

        assertThat(intake.admit(account, LIMIT)).isOne();
        assertThat(row("mentor_event", event))
                .containsEntry("disposition", "RECORDED")
                .containsEntry("reason", why.equals("expired") ? "EXPIRED" : "OWNER_REFUSED");
        assertThat(requests(review)).isEmpty();
        // The fence refuses a new record of a blocked author.
        assertThat(records(review))
                .containsExactlyElementsOf(
                        why.equals("expired")
                                ? List.of("PERSON SILENT NOT_WRITTEN", "WORK SILENT NO_FEEDBACK")
                                : List.of("WORK SILENT NO_FEEDBACK"));
    }

    /** The review ended before intake refused its event: nothing else would end the open records. */
    @Test
    void shouldEndTheOpenRecordsOfAReviewWhoseEventOpensNoRequest() {
        Sealed review = seeds.sealed("MENTOR");
        seeds.event(review, "now()");
        open(review);
        owner.update("UPDATE account SET status = 'BLOCKED' WHERE id = ?", account);
        double work = notWritten("on_work");
        double page = notWritten("practice_page");

        assertThat(intake.admit(account, LIMIT)).isOne();

        assertThat(records(review)).containsExactly("PERSON SILENT PERSON_NOT_ELIGIBLE", "WORK SILENT NO_FEEDBACK");
        assertThat(notWritten("on_work")).as("nothing failed").isEqualTo(work);
        assertThat(notWritten("practice_page")).isEqualTo(page);
    }

    /** A newer review of the work that sealed says more than that nothing was written. */
    @Test
    void shouldSayThatANewerReviewTookOverWhenTheEventExpiredAfterIt() {
        Sealed review = seeds.sealed("MENTOR");
        seeds.event(review, "now() - interval '25 hours'");
        owner.update(
                "INSERT INTO review(id, workspace_id, item_id,item_kind, kind, item_version, origin, ordered_at, version_kind,"
                        + " audience, status, completed_at, sealed_at)"
                        + " SELECT gen_random_uuid(), r.workspace_id, r.item_id,r.item_kind, 'ITEM', 'v2', 'REQUEST',"
                        + " r.ordered_at + interval '1 minute', 'ITEM_REVISION', 'PERSONAL', 'COMPLETE', now(), now()"
                        + " FROM review r WHERE r.id = ?",
                review.review());

        assertThat(intake.admit(account, LIMIT)).isOne();

        assertThat(records(review)).containsExactly("PERSON SILENT NEWER_REVIEW", "WORK SILENT NEWER_REVIEW");
    }

    @Test
    void shouldRecordAMismatchWhenTheReviewIsNotPinnedToTheMentor() {
        Sealed review = seeds.sealed("WORK_PLACE");
        UUID event = seeds.event(review, "now()");

        assertThat(intake.admit(account, LIMIT)).isOne();

        assertThat(row("mentor_event", event))
                .containsEntry("disposition", "RECORDED")
                .containsEntry("reason", "EVENT_MISMATCH")
                .containsEntry("request_id", null);
        assertThat(requests(review)).isEmpty();
    }

    /** An event can be refused while its review runs. The comment that requested the review is answered at its end. */
    @ParameterizedTest
    @ValueSource(strings = {"MENTOR", "WORK_PLACE"})
    void shouldAnswerTheRequestingCommentAtTheEndOfTheReviewWhenItsEventWasRefusedBefore(String producer) {
        Sealed review = seeds.running(producer);
        seeds.requestedByComment(review.review());
        owner.update("UPDATE review_job SET admission_digest = ? WHERE id = ?", "b".repeat(64), review.job());
        if (producer.equals("MENTOR")) {
            var _ = seeds.event(review, "now()");
            assertThat(intake.admit(account, LIMIT)).isOne();
        } else {
            assertThat(placeAttempts.admit(seeds.placeEvent(review), LIMIT)).isOne();
        }
        assertThat(disposition(review)).isEqualTo("RECORDED");
        assertThat(seeds.commentAnswers()).isZero();

        owner.update("UPDATE review SET status = 'COMPLETE', completed_at = now() WHERE id = ?", review.review());
        var end = new ReviewEnded.End(
                workspace,
                review.review(),
                false,
                FeedbackProducerSelection.PULL_REQUEST,
                ReviewStatus.COMPLETE,
                null,
                new TreeSet<>(Set.of(account)),
                Set.of());
        new TransactionTemplate(transactions).executeWithoutResult(status -> reviewEnded.reviewEnded(end));

        Awaitility.await().atMost(Duration.ofSeconds(30)).until(() -> seeds.commentAnswers() == 1);
    }

    private @Nullable String disposition(Sealed review) {
        return owner.queryForObject(
                "SELECT disposition FROM mentor_event WHERE review_id = ?", String.class, review.review());
    }

    /** V3: the event's own job no longer holds the admission that the event names. */
    @Test
    void shouldRecordAMismatchWhenTheEventsOwnJobHoldsAnotherAdmission() {
        Sealed review = seeds.sealed("MENTOR");
        UUID event = seeds.event(review, "now()");
        owner.update("UPDATE review_job SET admission_digest = ? WHERE id = ?", "b".repeat(64), review.job());

        assertThat(intake.admit(account, LIMIT)).isOne();

        assertThat(row("mentor_event", event)).containsEntry("reason", "EVENT_MISMATCH");
        assertThat(requests(review)).isEmpty();
    }

    /**
     * V69: a later job of the pinned review has its own admission. The intake compares only with the event's own job,
     * and once the request settled, a later pass writes nothing for the review.
     */
    @Test
    void shouldCompareOnlyWithTheEventsOwnJobAndWriteNothingAfterTheRequestSettled() {
        Sealed review = seeds.sealed("MENTOR");
        UUID event = seeds.event(review, "now()");
        seeds.job(review.review(), "c".repeat(64));

        assertThat(intake.admit(account, LIMIT)).isOne();
        UUID request = (UUID) Objects.requireNonNull(row("mentor_event", event).get("request_id"));
        overdue(request);
        assertThat(attempts.control(account, MentorRequest.Kind.REVIEW, LIMIT)).isOne();

        assertThat(intake.admit(account, LIMIT)).isZero();
        assertThat(attempts.control(account, MentorRequest.Kind.REVIEW, LIMIT)).isZero();
        assertThat(requests(review)).containsExactly(request);
        assertThat(attemptCount(review)).isOne();
        assertThat(owner.queryForObject(
                        "SELECT count(*) FROM mentor_event WHERE review_id = ?", Long.class, review.review()))
                .isOne();
    }

    /** In a team workspace the workspace can choose the model for an author who made no AI choice. */
    @Test
    void shouldOpenARequestForAnAuthorWithoutAnAiChoice() {
        Sealed review = seeds.sealed("MENTOR");
        UUID event = seeds.event(review, "now()");
        owner.update("UPDATE account SET ai_choice = NULL, ai_choice_at = NULL WHERE id = ?", account);

        assertThat(intake.admit(account, LIMIT)).isOne();

        assertThat(row("mentor_event", event))
                .containsEntry("disposition", "OPENED")
                .containsEntry("reason", null);
        assertThat(requests(review)).hasSize(1);
    }

    @Test
    void shouldRequireAnAiChoiceInAPersonalSpace() {
        long space = PersonalSpaceFixtures.insert(owner, account);
        owner.update("UPDATE workspace SET practices_enabled = true WHERE id = ?", space);
        var personal = new MentorReviewFixture(owner, account, space);
        Sealed review = personal.sealed("MENTOR");
        UUID event = personal.event(review, "now()");
        owner.update("UPDATE account SET ai_choice = NULL, ai_choice_at = NULL WHERE id = ?", account);

        assertThat(intake.admit(account, LIMIT)).isOne();

        assertThat(row("mentor_event", event)).containsEntry("reason", "AUTHOR_NOT_CONSENTING");
        assertThat(requests(review)).isEmpty();
    }

    @Test
    void shouldRecordTheEventWithoutARequestWhenPracticesAreOff() {
        Sealed review = seeds.sealed("MENTOR");
        UUID event = seeds.event(review, "now()");
        owner.update("UPDATE workspace SET practices_enabled = false WHERE id = ?", workspace);

        assertThat(intake.admit(account, LIMIT)).isOne();

        assertThat(row("mentor_event", event)).containsEntry("reason", "FEATURE_OFF");
        assertThat(requests(review)).isEmpty();
        assertThat(records(review)).containsExactly("PERSON SILENT NO_FEEDBACK", "WORK SILENT NO_FEEDBACK");
    }

    @Test
    void shouldKeepTheAuthorEligibleWhenTheRequestExpiresDuringAPause() {
        UUID request = opened();
        owner.update("UPDATE workspace SET status = 'SUSPENDED' WHERE id = ?", workspace);
        overdue(request);

        assertThat(attempts.control(account, MentorRequest.Kind.REVIEW, LIMIT)).isOne();

        assertThat(recordsOf(request)).contains("PERSON SILENT NOT_WRITTEN");
    }

    @Test
    void shouldOpenOnlyTheReviewRequestedAfterTheAuthorRejoined() {
        var requested = owner.queryForObject("SELECT clock_timestamp()", Timestamp.class);
        rejoin();
        // Both reviews sealed after the return. Only the first request predates it.
        Sealed before = seeds.sealed("MENTOR");
        owner.update("UPDATE review SET created_at = ? WHERE id = ?", requested, before.review());
        UUID earlier = seeds.event(before, "now()");
        Sealed after = seeds.sealed("MENTOR");
        seeds.event(after, "now()");

        assertThat(intake.admit(account, LIMIT)).isEqualTo(2);

        assertThat(row("mentor_event", earlier)).containsEntry("reason", "AUTHOR_NOT_MEMBER");
        assertThat(requests(before)).isEmpty();
        assertThat(attemptCount(before)).isZero();
        assertThat(requests(after)).hasSize(1);
        assertThat(attemptCount(after)).isOne();
    }

    @Test
    void shouldRecordTheAuthorAsIneligibleWhenTheyRejoinedBeforeTheRequestExpired() {
        UUID request = opened();
        rejoin();
        overdue(request);

        assertThat(attempts.control(account, MentorRequest.Kind.REVIEW, LIMIT)).isOne();

        assertThat(recordsOf(request)).contains("PERSON SILENT PERSON_NOT_ELIGIBLE");
    }

    private void rejoin() {
        owner.update(
                "UPDATE membership SET left_at = now() WHERE workspace_id = ? AND account_id = ?", workspace, account);
        owner.update(
                "UPDATE membership SET left_at = NULL WHERE workspace_id = ? AND account_id = ?", workspace, account);
    }

    /** V8: an author who chose No AI before intake, or whose account has not signed in, gets no request. */
    @ParameterizedTest
    @ValueSource(strings = {"ai_choice = 'NO_AI'", "status = 'UNCLAIMED'"})
    void shouldRecordAnAuthorWhoDoesNotConsent(String change) {
        Sealed review = seeds.sealed("MENTOR");
        UUID event = seeds.event(review, "now()");
        owner.update("UPDATE account SET " + change + " WHERE id = ?", account);

        assertThat(intake.admit(account, LIMIT)).isOne();

        assertThat(row("mentor_event", event))
                .containsEntry("disposition", "RECORDED")
                .containsEntry("reason", "AUTHOR_NOT_CONSENTING");
        assertThat(requests(review)).isEmpty();
        assertThat(records(review)).containsExactly("PERSON SILENT PERSON_NOT_ELIGIBLE", "WORK SILENT NO_FEEDBACK");
    }

    /** Comments on the work govern only the copy on the work. An author who turned them off still gets a request. */
    @Test
    void shouldOpenARequestForAnAuthorWhoTurnedOffCommentsOnTheWork() {
        Sealed review = seeds.sealed("MENTOR");
        UUID event = seeds.event(review, "now()");
        owner.update("UPDATE account SET feedback_delivery_enabled = false WHERE id = ?", account);

        assertThat(intake.admit(account, LIMIT)).isOne();

        assertThat(row("mentor_event", event))
                .containsEntry("disposition", "OPENED")
                .containsEntry("reason", null);
        assertThat(requests(review)).hasSize(1);
    }

    /** V11: an author who left the workspace or is hidden in it before intake gets no request. */
    @ParameterizedTest
    @ValueSource(strings = {"left_at = now()", "hidden = true"})
    void shouldRecordAnAuthorWhoIsNoCurrentVisibleMember(String change) {
        Sealed review = seeds.sealed("MENTOR");
        UUID event = seeds.event(review, "now()");
        owner.update(
                "UPDATE membership SET " + change + " WHERE workspace_id = ? AND account_id = ?", workspace, account);

        assertThat(intake.admit(account, LIMIT)).isOne();

        assertThat(row("mentor_event", event)).containsEntry("reason", "AUTHOR_NOT_MEMBER");
        assertThat(requests(review)).isEmpty();
    }

    /** V12: the write fence refuses a blocked or deleting author, so intake opens nothing and writes no owner row. */
    @ParameterizedTest
    @ValueSource(strings = {"BLOCKED", "DELETING"})
    void shouldRecordAnAuthorThatTheWriteFenceRefuses(String status) {
        Sealed review = seeds.sealed("MENTOR");
        UUID event = seeds.event(review, "now()");
        owner.update("UPDATE account SET status = ? WHERE id = ?", status, account);

        assertThat(intake.admit(account, LIMIT)).isOne();

        assertThat(row("mentor_event", event)).containsEntry("reason", "OWNER_REFUSED");
        assertThat(requests(review)).isEmpty();
        assertThat(owner.queryForObject("SELECT count(*) FROM mentor_owner WHERE account_id = ?", Long.class, account))
                .isZero();
    }

    /**
     * A blocked or erasing author's overdue review work still ends, so the account leaves the pass's list. An ending
     * writes no content.
     */
    @ParameterizedTest
    @ValueSource(strings = {"BLOCKED", "DELETING"})
    void shouldExpireTheOverdueWorkOfAnAuthorThatTheWriteFenceRefuses(String status) {
        UUID request = opened();
        overdue(request);
        owner.update("UPDATE account SET status = ? WHERE id = ?", status, account);

        assertThat(attempts.control(account, MentorRequest.Kind.REVIEW, LIMIT)).isOne();

        assertThat(row("mentor_request", request))
                .containsEntry("state", "EXPIRED")
                .containsEntry("work_outcome", "NOT_RUN");
        assertThat(intake.owners(account - 1, 1)).doesNotContain(account);
    }

    /**
     * The control pass reads a request's overdue reason without a lock, then locks the request only at the version that
     * read saw: a newer version's attempt is not the one whose time ran out.
     */
    @Test
    void shouldLockAnOverdueRequestOnlyAtTheVersionItsReasonWasReadFor() {
        UUID request = opened();
        Boolean moved = new TransactionTemplate(transactions).execute(status -> {
            owners.ofJob(account);
            return attemptRows.lockLiveOrSkip(account, request, 2).isEmpty()
                    && attemptRows.lockLiveOrSkip(account, request, 1).isPresent();
        });

        assertThat(moved).isTrue();
    }

    /** V31: while the flag is off the pass does nothing; on enable, an event past its deadline opens no late work. */
    @Test
    void shouldDoNothingWhileTheFlagIsOffAndRecordAnExpiredEventOnceItIsOn() {
        Sealed review = seeds.sealed("MENTOR");
        UUID event = seeds.event(review, "now() - interval '25 hours'");

        new MentorReviewPass(
                        new MentorReviewProperties(false),
                        intake,
                        attempts,
                        teamAttempts,
                        placeAttempts,
                        new SimpleMeterRegistry())
                .run();
        assertThat(row("mentor_event", event)).containsEntry("disposition", "PENDING");

        new MentorReviewPass(
                        new MentorReviewProperties(true),
                        intake,
                        attempts,
                        teamAttempts,
                        placeAttempts,
                        new SimpleMeterRegistry())
                .run();
        assertThat(row("mentor_event", event))
                .containsEntry("disposition", "RECORDED")
                .containsEntry("reason", "EXPIRED");
        assertThat(requests(review)).isEmpty();
    }

    /** V7: the control pass expires a review request whose deadline passed, queued or leased, with no outcome run. */
    @ParameterizedTest
    @ValueSource(booleans = {false, true})
    void shouldExpireAReviewRequestWhoseDeadlinePassed(boolean leased) {
        UUID request = opened();
        if (leased) lease(request, 1, "now() + interval '1 minute'");
        overdue(request);

        assertThat(attempts.control(account, MentorRequest.Kind.REVIEW, LIMIT)).isOne();

        assertThat(row("mentor_request", request))
                .containsEntry("state", "EXPIRED")
                .containsEntry("end_reason", "DEADLINE_PASSED")
                .containsEntry("work_outcome", "NOT_RUN")
                .containsEntry("advice_outcome", "NOT_RUN")
                .containsEntry("contact_outcome", "NOT_RUN")
                .containsEntry("post_outcome", null);
        assertThat(attemptEnds(request)).containsExactly("ENDED REQUEST_EXPIRED");
        assertThat(recordsOf(request)).containsExactly("PERSON SILENT NOT_WRITTEN", "WORK SILENT NO_FEEDBACK");
    }

    /** No attempt asked the person after the change, so the end of the request asks: a private cause is no failure. */
    @ParameterizedTest
    @ValueSource(
            strings = {
                "UPDATE account SET ai_choice = 'NO_AI' WHERE id = ?",
                "UPDATE account SET status = 'BLOCKED' WHERE id = ?",
                "UPDATE membership SET hidden = true WHERE account_id = ?",
                "UPDATE membership SET left_at = now() WHERE account_id = ?"
            })
    void shouldNotCallItAFailureWhenTheRequestOfAPersonWhoMayNotReceiveRunsOut(String change) {
        UUID request = opened();
        overdue(request);
        owner.update(change, account);
        double work = notWritten("on_work");

        assertThat(attempts.control(account, MentorRequest.Kind.REVIEW, LIMIT)).isOne();

        // The fence refuses a new record of a blocked author.
        assertThat(recordsOf(request)).contains("WORK SILENT NO_FEEDBACK").doesNotContain("PERSON SILENT NOT_WRITTEN");
        assertThat(notWritten("on_work")).isEqualTo(work);
    }

    /** A lapsed lease with no claim left fails the request; one with a claim left stays for a reclaim. */
    @Test
    void shouldFailAReviewRequestWhoseAttemptRanOutOfClaimsAndKeepOneThatCanBeReclaimed() {
        double work = notWritten("on_work");
        double page = notWritten("practice_page");
        UUID exhausted = opened();
        lease(exhausted, MentorAttempt.MAX_CLAIMS, "now() - interval '1 second'");

        assertThat(attempts.control(account, MentorRequest.Kind.REVIEW, LIMIT)).isOne();
        assertThat(row("mentor_request", exhausted))
                .containsEntry("state", "FAILED")
                .containsEntry("end_reason", "ATTEMPTS_EXHAUSTED")
                .containsEntry("work_outcome", "NOT_RUN");
        assertThat(attemptEnds(exhausted)).containsExactly("ENDED ATTEMPTS_EXHAUSTED");
        assertThat(recordsOf(exhausted)).containsExactly("PERSON SILENT NOT_WRITTEN", "WORK SILENT NO_FEEDBACK");
        assertThat(notWritten("on_work")).isEqualTo(work);
        assertThat(notWritten("practice_page")).isEqualTo(page + 1);

        UUID reclaimable = opened();
        lease(reclaimable, MentorAttempt.MAX_CLAIMS - 1, "now() - interval '1 second'");
        assertThat(attempts.control(account, MentorRequest.Kind.REVIEW, LIMIT)).isZero();
        assertThat(row("mentor_request", reclaimable)).containsEntry("state", "RUNNING");
        assertThat(recordsOf(reclaimable)).isEmpty();
    }

    /** The control pass never waits: a held attempt, or a held review, keeps its request live until the next pass. */
    @ParameterizedTest
    @ValueSource(strings = {"mentor_attempt", "review"})
    void shouldLeaveARequestLiveWhileAnotherTransitionHoldsItsRow(String held) throws Exception {
        UUID request = opened();
        overdue(request);
        var locked = new CountDownLatch(1);
        var release = new CountDownLatch(1);
        var other = CompletableFuture.runAsync(() -> ownerTransaction().executeWithoutResult(status -> {
            owner.queryForList(
                    held.equals("review")
                            ? "SELECT 1 FROM review WHERE id = (SELECT review_id FROM mentor_request WHERE id = ?)"
                                    + " FOR UPDATE"
                            : "SELECT 1 FROM mentor_attempt WHERE request_id = ? FOR UPDATE",
                    Integer.class,
                    request);
            locked.countDown();
            await(release);
        }));
        locked.await();

        try {
            assertThat(attempts.control(account, MentorRequest.Kind.REVIEW, LIMIT))
                    .isZero();
            assertThat(row("mentor_request", request)).containsEntry("state", "OPEN");
            assertThat(attemptEnds(request)).isEmpty();
        } finally {
            release.countDown();
            other.join();
        }

        assertThat(attempts.control(account, MentorRequest.Kind.REVIEW, LIMIT)).isOne();
        assertThat(row("mentor_request", request)).containsEntry("state", "EXPIRED");
    }

    /** The control pass of one kind leaves the other kind's requests alone. */
    @Test
    void shouldLeaveAReviewRequestToTheReviewKindsControlPass() {
        UUID request = opened();
        overdue(request);

        assertThat(attempts.control(account, MentorRequest.Kind.MESSAGE, LIMIT)).isZero();

        assertThat(row("mentor_request", request)).containsEntry("state", "OPEN");
    }

    /** The owner list names an account while it has review work, and only by its id. */
    @Test
    void shouldListAnAccountOnlyWhileItHasReviewWork() {
        Sealed review = seeds.sealed("MENTOR");
        UUID event = seeds.event(review, "now()");
        assertThat(intake.owners(account - 1, 1)).containsExactly(account);

        assertThat(intake.admit(account, LIMIT)).isOne();
        assertThat(intake.owners(account - 1, 1)).containsExactly(account);

        overdue((UUID) Objects.requireNonNull(row("mentor_event", event).get("request_id")));
        assertThat(attempts.control(account, MentorRequest.Kind.REVIEW, LIMIT)).isOne();
        assertThat(intake.owners(account - 1, 1)).doesNotContain(account);
    }

    private UUID opened() {
        Sealed review = seeds.sealed("MENTOR");
        UUID event = seeds.event(review, "now()");
        assertThat(intake.admit(account, LIMIT)).isOne();
        return (UUID) Objects.requireNonNull(row("mentor_event", event).get("request_id"));
    }

    private void overdue(UUID request) {
        owner.update("UPDATE mentor_request SET deadline = now() - interval '1 second' WHERE id = ?", request);
        owner.update("UPDATE mentor_attempt SET deadline = now() - interval '1 second' WHERE request_id = ?", request);
    }

    private void lease(UUID request, int claims, String leasedUntil) {
        owner.update("UPDATE mentor_request SET state = 'RUNNING' WHERE id = ?", request);
        owner.update(
                "UPDATE mentor_attempt SET state = 'LEASED', lease_epoch = ?, lease_token = gen_random_uuid(),"
                        + " claims = ?, leased_until = " + leasedUntil + " WHERE request_id = ?",
                claims,
                claims,
                request);
    }

    private List<@Nullable String> attemptEnds(UUID request) {
        return owner.queryForList(
                "SELECT state || ' ' || end_reason FROM mentor_attempt WHERE request_id = ? AND ended_at IS NOT NULL",
                String.class,
                request);
    }

    /** The records of a review whose mentor still writes, as the end of the review leaves them. */
    private void open(Sealed review) {
        owner.update("""
                INSERT INTO review_feedback(id, workspace_id, review_id, audience, account_id, state)
                VALUES (gen_random_uuid(), ?, ?, 'WORK', NULL, 'OPEN'), (gen_random_uuid(), ?, ?, 'PERSON', ?, 'OPEN')
                """, workspace, review.review(), workspace, review.review(), account);
    }

    private List<@Nullable String> records(Sealed review) {
        return records(review.review());
    }

    private List<@Nullable String> recordsOf(UUID request) {
        return records(
                (UUID) Objects.requireNonNull(row("mentor_request", request).get("review_id")));
    }

    private List<@Nullable String> records(UUID review) {
        return owner.queryForList(
                "SELECT concat_ws(' ', audience, state, reason) FROM review_feedback WHERE review_id = ? ORDER BY audience",
                String.class,
                review);
    }

    private List<@Nullable UUID> requests(Sealed review) {
        return owner.queryForList("SELECT id FROM mentor_request WHERE review_id = ?", UUID.class, review.review());
    }

    private long attemptCount(Sealed review) {
        return Objects.requireNonNull(owner.queryForObject(
                "SELECT count(*) FROM mentor_attempt a JOIN mentor_request r ON r.id = a.request_id"
                        + " WHERE r.review_id = ?",
                Long.class,
                review.review()));
    }

    private Map<String, @Nullable Object> row(String table, UUID id) {
        return owner.queryForMap("SELECT * FROM " + table + " WHERE id = ?", id);
    }

    /** A transaction on the owner's connection, so its row locks hold until it ends, as another replica's would. */
    private TransactionTemplate ownerTransaction() {
        return new TransactionTemplate(new DataSourceTransactionManager(Objects.requireNonNull(owner.getDataSource())));
    }

    private static void await(CountDownLatch latch) {
        try {
            latch.await();
        } catch (InterruptedException interrupted) {
            Thread.currentThread().interrupt();
            throw new IllegalStateException(interrupted);
        }
    }

    private double notWritten(String destination) {
        return registry.get(FeedbackMetrics.FEEDBACK_SETTLED)
                .tags("destination", destination, "state", "withheld", "reason", "not_written")
                .counter()
                .count();
    }
}

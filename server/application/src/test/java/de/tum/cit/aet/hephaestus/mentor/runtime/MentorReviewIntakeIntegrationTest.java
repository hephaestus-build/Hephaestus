package de.tum.cit.aet.hephaestus.mentor.runtime;

import static org.assertj.core.api.Assertions.assertThat;

import de.tum.cit.aet.hephaestus.core.auth.domain.AccountRepository;
import de.tum.cit.aet.hephaestus.core.auth.domain.IdentityRepository;
import de.tum.cit.aet.hephaestus.core.privacy.spi.OwnerScope;
import de.tum.cit.aet.hephaestus.integration.core.connection.IdentityProviderRepository;
import de.tum.cit.aet.hephaestus.mentor.runtime.MentorReviewFixture.Sealed;
import de.tum.cit.aet.hephaestus.testconfig.BaseIntegrationTest;
import de.tum.cit.aet.hephaestus.testconfig.PostgreSQLTestContainer;
import de.tum.cit.aet.hephaestus.workspace.WorkspaceRepository;
import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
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

    @Autowired
    private MentorTeamAttempts teamAttempts;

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

    private MentorReviewFixture seeds;
    private long account;
    private long workspace;

    @BeforeEach
    void setUp() {
        seeds = MentorReviewFixture.member(owner, workspaces, accounts, identities, providers);
        account = seeds.account();
        workspace = seeds.workspace();
    }

    /** V1: the event opens request v1 of its review with one queued background attempt, due by the seal plus 2 h. */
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
                        "SELECT r.deadline = e.occurred_at + interval '2 hours' FROM mentor_request r"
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
     * refuses, is recorded without the review's key. A purge that holds the review then waits for nothing that this
     * pass holds.
     */
    @ParameterizedTest
    @ValueSource(strings = {"expired", "refused"})
    void shouldRecordAnEventThatCanOpenNoRequestWithoutTakingItsReview(String why) throws Exception {
        Sealed review = seeds.sealed("MENTOR");
        UUID event = seeds.event(review, why.equals("expired") ? "now() - interval '3 hours'" : "now()");
        if (why.equals("refused")) owner.update("UPDATE account SET status = 'BLOCKED' WHERE id = ?", account);
        var locked = new CountDownLatch(1);
        var release = new CountDownLatch(1);
        var purge = CompletableFuture.runAsync(() -> ownerTransaction().executeWithoutResult(status -> {
            owner.queryForList("SELECT 1 FROM review WHERE id = ? FOR UPDATE", Integer.class, review.review());
            locked.countDown();
            await(release);
        }));
        locked.await();

        try {
            assertThat(CompletableFuture.supplyAsync(() -> intake.admit(account, LIMIT))
                            .get(30, TimeUnit.SECONDS))
                    .isOne();
            assertThat(row("mentor_event", event))
                    .containsEntry("disposition", "RECORDED")
                    .containsEntry("reason", why.equals("expired") ? "EXPIRED" : "OWNER_REFUSED");
        } finally {
            release.countDown();
            purge.join();
        }
        assertThat(requests(review)).isEmpty();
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

    /** V8: an author who withdrew consent before intake gets no request. */
    @ParameterizedTest
    @ValueSource(strings = {"ai_choice = NULL, ai_choice_at = NULL", "ai_choice = 'NO_AI'", "status = 'UNCLAIMED'"})
    void shouldRecordAnAuthorWhoDoesNotConsent(String change) {
        Sealed review = seeds.sealed("MENTOR");
        UUID event = seeds.event(review, "now()");
        owner.update("UPDATE account SET " + change + " WHERE id = ?", account);

        assertThat(intake.admit(account, LIMIT)).isOne();

        assertThat(row("mentor_event", event))
                .containsEntry("disposition", "RECORDED")
                .containsEntry("reason", "AUTHOR_NOT_CONSENTING");
        assertThat(requests(review)).isEmpty();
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

    /**
     * The seal writes the event while its review is still open, and the completion pass closes the review later. A pass
     * before the close leaves the event waiting and does not count it, and still opens a later event of a closed
     * review. The first pass after the close opens the request.
     */
    @ParameterizedTest
    @ValueSource(strings = {"QUEUED", "RUNNING"})
    void shouldLeaveTheEventWaitingUntilItsReviewCloses(String status) {
        Sealed open = seeds.sealed("MENTOR", status);
        UUID waiting = seeds.event(open, "now() - interval '1 minute'");
        Sealed closed = seeds.sealed("MENTOR");
        UUID ready = seeds.event(closed, "now()");

        assertThat(intake.admit(account, LIMIT)).isOne();

        assertThat(row("mentor_event", waiting))
                .containsEntry("disposition", "PENDING")
                .containsEntry("reason", null);
        assertThat(requests(open)).isEmpty();
        assertThat(row("mentor_event", ready)).containsEntry("disposition", "OPENED");

        owner.update("UPDATE review SET status = 'COMPLETE', completed_at = now() WHERE id = ?", open.review());
        assertThat(intake.admit(account, LIMIT)).isOne();

        assertThat(row("mentor_event", waiting)).containsEntry("disposition", "OPENED");
        assertThat(requests(open)).hasSize(1);
    }

    /** A review that ended complete or partial leaves results for the mentor, so the first pass opens its request. */
    @ParameterizedTest
    @ValueSource(strings = {"COMPLETE", "PARTIAL"})
    void shouldOpenTheEventOfAReviewThatEndedWithResults(String status) {
        Sealed review = seeds.sealed("MENTOR", status);
        UUID event = seeds.event(review, "now()");

        assertThat(intake.admit(account, LIMIT)).isOne();

        assertThat(row("mentor_event", event)).containsEntry("disposition", "OPENED");
        assertThat(requests(review)).hasSize(1);
    }

    /** A review that ended failed or cancelled has no results for the mentor, so the first pass records its event. */
    @ParameterizedTest
    @ValueSource(strings = {"FAILED", "CANCELLED"})
    void shouldRecordTheEventOfAReviewThatEndedUnfinished(String status) {
        Sealed review = seeds.sealed("MENTOR", status);
        UUID event = seeds.event(review, "now()");

        assertThat(intake.admit(account, LIMIT)).isOne();

        assertThat(row("mentor_event", event))
                .containsEntry("disposition", "RECORDED")
                .containsEntry("reason", "REVIEW_UNFINISHED");
        assertThat(requests(review)).isEmpty();
    }

    /** A review that is still open at the end of its event's lifetime gets no late work: the event expires. */
    @ParameterizedTest
    @CsvSource({"1 hour 59 minutes, PENDING", "2 hours, RECORDED"})
    void shouldExpireTheEventOfAReviewStillOpenAtTheEndOfItsLifetime(String age, String disposition) {
        Sealed review = seeds.sealed("MENTOR", "RUNNING");
        UUID event = seeds.event(review, "now() - interval '" + age + "'");
        boolean expired = disposition.equals("RECORDED");

        assertThat(intake.admit(account, LIMIT)).isEqualTo(expired ? 1 : 0);

        assertThat(row("mentor_event", event))
                .containsEntry("disposition", disposition)
                .containsEntry("reason", expired ? "EXPIRED" : null);
        assertThat(requests(review)).isEmpty();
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
        UUID event = seeds.event(review, "now() - interval '3 hours'");

        new MentorReviewPass(
                        new MentorReviewProperties(false), intake, attempts, teamAttempts, new SimpleMeterRegistry())
                .run();
        assertThat(row("mentor_event", event)).containsEntry("disposition", "PENDING");

        new MentorReviewPass(
                        new MentorReviewProperties(true), intake, attempts, teamAttempts, new SimpleMeterRegistry())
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
    }

    /** A lapsed lease with no claim left fails the request; one with a claim left stays for a reclaim. */
    @Test
    void shouldFailAReviewRequestWhoseAttemptRanOutOfClaimsAndKeepOneThatCanBeReclaimed() {
        UUID exhausted = opened();
        lease(exhausted, MentorAttempt.MAX_CLAIMS, "now() - interval '1 second'");

        assertThat(attempts.control(account, MentorRequest.Kind.REVIEW, LIMIT)).isOne();
        assertThat(row("mentor_request", exhausted))
                .containsEntry("state", "FAILED")
                .containsEntry("end_reason", "ATTEMPTS_EXHAUSTED")
                .containsEntry("work_outcome", "NOT_RUN");
        assertThat(attemptEnds(exhausted)).containsExactly("ENDED ATTEMPTS_EXHAUSTED");

        UUID reclaimable = opened();
        lease(reclaimable, MentorAttempt.MAX_CLAIMS - 1, "now() - interval '1 second'");
        assertThat(attempts.control(account, MentorRequest.Kind.REVIEW, LIMIT)).isZero();
        assertThat(row("mentor_request", reclaimable)).containsEntry("state", "RUNNING");
    }

    /** The control pass never waits: a held attempt keeps its request live until the next pass. */
    @Test
    void shouldLeaveARequestLiveWhileAnotherTransitionHoldsItsAttempt() throws Exception {
        UUID request = opened();
        overdue(request);
        var locked = new CountDownLatch(1);
        var release = new CountDownLatch(1);
        var other = CompletableFuture.runAsync(() -> ownerTransaction().executeWithoutResult(status -> {
            owner.queryForList("SELECT 1 FROM mentor_attempt WHERE request_id = ? FOR UPDATE", Integer.class, request);
            locked.countDown();
            await(release);
        }));
        locked.await();

        try {
            assertThat(attempts.control(account, MentorRequest.Kind.REVIEW, LIMIT))
                    .isZero();
            assertThat(row("mentor_request", request)).containsEntry("state", "OPEN");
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
}

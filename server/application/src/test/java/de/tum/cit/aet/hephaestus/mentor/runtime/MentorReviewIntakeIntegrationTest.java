package de.tum.cit.aet.hephaestus.mentor.runtime;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.AdditionalAnswers.delegatesTo;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.Mockito.doReturn;
import static org.mockito.Mockito.mock;

import de.tum.cit.aet.hephaestus.accounts.auth.domain.AccountRepository;
import de.tum.cit.aet.hephaestus.accounts.auth.domain.IdentityRepository;
import de.tum.cit.aet.hephaestus.accounts.identity.IdentityProviderRepository;
import de.tum.cit.aet.hephaestus.accounts.privacy.spi.OwnerScope;
import de.tum.cit.aet.hephaestus.accounts.privacy.spi.PersonDataCopyFence;
import de.tum.cit.aet.hephaestus.mentor.feedback.FeedbackOutcomes;
import de.tum.cit.aet.hephaestus.mentor.feedback.metrics.FeedbackMetrics;
import de.tum.cit.aet.hephaestus.mentor.runtime.MentorReviewFixture.Sealed;
import de.tum.cit.aet.hephaestus.testconfig.BaseIntegrationTest;
import de.tum.cit.aet.hephaestus.testconfig.OwnDoubles;
import de.tum.cit.aet.hephaestus.testconfig.PostgreSQLTestContainer;
import de.tum.cit.aet.hephaestus.workspaces.WorkspaceRepository;
import io.micrometer.core.instrument.MeterRegistry;
import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import java.time.Duration;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.function.IntSupplier;
import org.awaitility.Awaitility;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.context.ApplicationContext;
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
    private WorkspaceRepository workspaces;

    @Autowired
    private AccountRepository accounts;

    @Autowired
    private IdentityRepository identities;

    @Autowired
    private IdentityProviderRepository providers;

    @Autowired
    private PersonDataCopyFence copies;

    /** The table owner, which row-level security does not limit. */
    private final JdbcTemplate owner = PostgreSQLTestContainer.ownerJdbc();

    @Autowired
    private FeedbackOutcomes outcomes;

    @Autowired
    private ApplicationContext application;

    /** The feedback of the tests beside this one settles too, so this test counts only its own. */
    private final MeterRegistry registry = new SimpleMeterRegistry();

    private MentorReviewFixture seeds;
    private long account;
    private long workspace;

    @BeforeEach
    void setUp() {
        OwnDoubles.useWith(application, outcomes, registry);
        seeds = MentorReviewFixture.member(owner, workspaces, accounts, identities, providers);
        account = seeds.account();
        workspace = seeds.workspace();
    }

    /**
     * V1: the event opens request v1 of its review with one queued background attempt, due by the seal plus 24 h. V2: a
     * pass that replays after the first one committed finds the event opened and writes nothing. The owner list names
     * the account while it has review work, and only by its id.
     */
    @Test
    void shouldOpenOneReviewRequestWithOneQueuedBackgroundAttemptForAPendingEvent() {
        Sealed review = seeds.sealed("MENTOR");
        UUID event = seeds.event(review, "now()");
        assertThat(intake.owners(account - 1, 1)).containsExactly(account);

        assertThat(admitted()).isOne();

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
        assertThat(ownerRows()).isOne();
        assertThat(intake.owners(account - 1, 1)).containsExactly(account);

        assertThat(admitted()).as("a replay").isZero();
        assertThat(requests(review)).containsExactly(request);
        assertThat(attemptCount(review)).isOne();

        // Comments on the work govern only the copy on the work, and only No AI refuses the mentor. So an author who
        // turned comments off and made no choice still gets a request.
        Sealed quiet = seeds.sealed("MENTOR");
        UUID quietEvent = seeds.event(quiet, "now()");
        change("account", "feedback_delivery_enabled = false, ai_choice = NULL, ai_choice_at = NULL");

        assertThat(admitted()).isOne();

        assertThat(row("mentor_event", quietEvent))
                .containsEntry("disposition", "OPENED")
                .containsEntry("reason", null);
        assertThat(requests(quiet)).hasSize(1);

        overdue(request);
        overdue((UUID) Objects.requireNonNull(row("mentor_event", quietEvent).get("request_id")));
        assertThat(attempts.control(account, MentorRequest.Kind.REVIEW, LIMIT)).isEqualTo(2);
        assertThat(intake.owners(account - 1, 1)).doesNotContain(account);
    }

    /**
     * V2: a second pass never waits for the first; it skips the held owner row or the held event, and writes nothing. A
     * workspace purge that holds the review is skipped too: the purge then deletes the event by cascade, so a pass that
     * waited for the review at its request's key check while holding the event would deadlock with it.
     */
    @Test
    void shouldSkipWithoutWaitingWhileAnotherPassOrAPurgeHoldsItsRow() throws Exception {
        for (String held : new String[] {"mentor_owner", "mentor_event", "review"}) assertSkipsWhileHeld(held);
    }

    private void assertSkipsWhileHeld(String held) throws Exception {
        Sealed review = seeds.sealed("MENTOR");
        UUID event = seeds.event(review, "now()");
        // The owner row exists from the first pass of any of the account's reviews.
        owner.update(
                "INSERT INTO mentor_owner(account_id, created_at) VALUES (?, now()) ON CONFLICT DO NOTHING", account);
        var locked = new CountDownLatch(1);
        var release = new CountDownLatch(1);
        var other = CompletableFuture.runAsync(
                () -> ownerTransaction().executeWithoutResult(status -> {
                    if (held.equals("review")) {
                        owner.queryForList(
                                "SELECT 1 FROM review WHERE id = ? FOR UPDATE", Integer.class, review.review());
                    } else {
                        owner.queryForList(
                                "SELECT 1 FROM " + held + " WHERE account_id = ? FOR UPDATE", Integer.class, account);
                    }
                    locked.countDown();
                    await(release);
                }),
                Thread::startVirtualThread);
        locked.await();

        try {
            assertThat(CompletableFuture.supplyAsync(() -> admitted(), Thread::startVirtualThread)
                            .get(30, TimeUnit.SECONDS))
                    .as(held)
                    .isZero();
            assertThat(row("mentor_event", event)).as(held).containsEntry("disposition", "PENDING");
            assertThat(requests(review)).isEmpty();
        } finally {
            release.countDown();
            other.join();
        }

        assertThat(admitted()).as(held).isOne();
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
        if (why.equals("refused")) change("account", "status = 'DELETING'");
        var locked = new CountDownLatch(1);
        var release = new CountDownLatch(1);
        var deletion = CompletableFuture.runAsync(
                () -> ownerTransaction().executeWithoutResult(status -> {
                    owner.queryForList("SELECT 1 FROM review WHERE id = ? FOR UPDATE", Integer.class, review.review());
                    locked.countDown();
                    await(release);
                }),
                Thread::startVirtualThread);
        locked.await();

        try {
            assertThat(CompletableFuture.supplyAsync(() -> admitted(), Thread::startVirtualThread)
                            .get(30, TimeUnit.SECONDS))
                    .isZero();
            assertThat(row("mentor_event", event)).containsEntry("disposition", "PENDING");
            assertThat(records(review)).isEmpty();
        } finally {
            release.countDown();
            deletion.join();
        }

        assertThat(admitted()).isOne();
        assertThat(row("mentor_event", event))
                .containsEntry("disposition", "RECORDED")
                .containsEntry("reason", why.equals("expired") ? "EXPIRED" : "OWNER_REFUSED");
        assertThat(requests(review)).isEmpty();
        if (why.equals("refused")) assertThat(ownerRows()).isZero();
        // The fence refuses a new record of a blocked author.
        assertThat(records(review))
                .containsExactlyElementsOf(
                        why.equals("expired")
                                ? List.of("PERSON SILENT NOT_WRITTEN", "WORK SILENT NOT_WRITTEN")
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

        assertThat(admitted()).isOne();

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
                "INSERT INTO review(id, workspace_id, item_id, kind, item_version, origin, ordered_at, version_kind,"
                        + " audience, status, completed_at, sealed_at)"
                        + " SELECT gen_random_uuid(), r.workspace_id, r.item_id, 'ITEM', 'v2', 'REQUEST',"
                        + " r.ordered_at + interval '1 minute', 'ITEM_REVISION', 'PERSONAL', 'COMPLETE', now(), now()"
                        + " FROM review r WHERE r.id = ?",
                review.review());

        assertThat(admitted()).isOne();

        assertThat(records(review)).containsExactly("PERSON SILENT NEWER_REVIEW", "WORK SILENT NEWER_REVIEW");
    }

    /**
     * An event that opens no request is recorded with its reason. V12: the write fence refuses a blocked author, and
     * intake then writes no owner row either. V8: an author who withdrew consent before intake. V11: an author who left
     * the workspace or is hidden in it. V3: the event's own job no longer holds the admission that the event names.
     */
    @Test
    void shouldRecordWhyAnEventOpensNoRequest() {
        change("account", "status = 'BLOCKED'");
        assertRecorded("a blocked author", seeds.sealed("MENTOR"), "OWNER_REFUSED");
        assertThat(ownerRows()).isZero();

        change("account", "status = 'UNCLAIMED'");
        assertNotEligible("an unclaimed author");
        change("account", "status = 'ACTIVE', ai_choice = 'NO_AI', ai_choice_at = now()");
        assertNotEligible("an author who chose no AI");
        change("account", "ai_choice = 'CLOUD'");

        change("membership", "left_at = now()");
        assertRecorded("an author who left", seeds.sealed("MENTOR"), "AUTHOR_NOT_MEMBER");
        change("membership", "left_at = NULL, hidden = true");
        assertRecorded("a hidden author", seeds.sealed("MENTOR"), "AUTHOR_NOT_MEMBER");
        change("membership", "hidden = false");

        assertRecorded("a review that is not pinned to the mentor", seeds.sealed("WORK_PLACE"), "EVENT_MISMATCH");
        Sealed readmitted = seeds.sealed("MENTOR");
        owner.update("UPDATE review_job SET admission_digest = ? WHERE id = ?", "b".repeat(64), readmitted.job());
        assertRecorded("another admission of the event's own job", readmitted, "EVENT_MISMATCH");

        // The same author opens a request once nothing of this stands in the way.
        assertThat(row("mentor_request", opened())).containsEntry("state", "OPEN");
    }

    private void change(String table, String change) {
        if (table.equals("account")) {
            owner.update("UPDATE account SET " + change + " WHERE id = ?", account);
        } else {
            owner.update(
                    "UPDATE membership SET " + change + " WHERE workspace_id = ? AND account_id = ?",
                    workspace,
                    account);
        }
    }

    private void assertNotEligible(String event) {
        Sealed review = seeds.sealed("MENTOR");
        assertRecorded(event, review, "AUTHOR_NOT_CONSENTING");
        assertThat(records(review))
                .as(event)
                .containsExactly("PERSON SILENT PERSON_NOT_ELIGIBLE", "WORK SILENT NO_FEEDBACK");
    }

    private void assertRecorded(String event, Sealed review, String reason) {
        UUID id = seeds.event(review, "now()");
        assertThat(admitted()).as(event).isOne();
        assertThat(row("mentor_event", id))
                .as(event)
                .containsEntry("disposition", "RECORDED")
                .containsEntry("reason", reason)
                .containsEntry("request_id", null);
        assertThat(requests(review)).as(event).isEmpty();
    }

    private Long ownerRows() {
        return Objects.requireNonNull(
                owner.queryForObject("SELECT count(*) FROM mentor_owner WHERE account_id = ?", Long.class, account));
    }

    /**
     * A refused event waits while its review runs: the end of the review would find no decision and leave the comment
     * that requested it without an answer. Once the review ended, the event is recorded and the comment is answered.
     */
    @ParameterizedTest
    @ValueSource(strings = {"MENTOR", "WORK_PLACE"})
    void shouldRecordARefusedEventOnlyOnceItsReviewEndedAndThenAnswerTheRequestingComment(String producer) {
        Sealed review = seeds.running(producer);
        seeds.requestedByComment(review.review());
        owner.update("UPDATE review_job SET admission_digest = ? WHERE id = ?", "b".repeat(64), review.job());
        IntSupplier admit;
        if (producer.equals("MENTOR")) {
            var _ = seeds.event(review, "now()");
            admit = () -> admitted();
        } else {
            var place = seeds.placeEvent(review);
            admit = () -> {
                try (var _ = copies.capture()) {
                    return placeAttempts.admit(place, LIMIT);
                }
            };
        }

        assertThat(admit.getAsInt()).isZero();
        assertThat(disposition(review)).isEqualTo("PENDING");

        owner.update("UPDATE review SET status = 'COMPLETE', completed_at = now() WHERE id = ?", review.review());
        assertThat(admit.getAsInt()).isOne();
        assertThat(disposition(review)).isEqualTo("RECORDED");
        Awaitility.await().atMost(Duration.ofSeconds(30)).until(() -> seeds.commentAnswers() == 1);
    }

    private @Nullable String disposition(Sealed review) {
        return owner.queryForObject(
                "SELECT disposition FROM mentor_event WHERE review_id = ?", String.class, review.review());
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

        assertThat(admitted()).isOne();
        UUID request = (UUID) Objects.requireNonNull(row("mentor_event", event).get("request_id"));
        overdue(request);
        assertThat(attempts.control(account, MentorRequest.Kind.REVIEW, LIMIT)).isOne();

        assertThat(admitted()).isZero();
        assertThat(attempts.control(account, MentorRequest.Kind.REVIEW, LIMIT)).isZero();
        assertThat(requests(review)).containsExactly(request);
        assertThat(attemptCount(review)).isOne();
        assertThat(owner.queryForObject(
                        "SELECT count(*) FROM mentor_event WHERE review_id = ?", Long.class, review.review()))
                .isOne();
    }

    /**
     * A blocked or erasing author's overdue review work still ends, so the account leaves the pass's list. An ending
     * writes no content.
     */
    @Test
    void shouldExpireTheOverdueWorkOfAnAuthorThatTheWriteFenceRefuses() {
        UUID first = opened();
        UUID second = opened();
        overdue(first);
        change("account", "status = 'BLOCKED'");
        assertExpired("BLOCKED", first, "WORK SILENT NO_FEEDBACK");

        overdue(second);
        change("account", "status = 'DELETING'");
        assertExpired("DELETING", second, "WORK SILENT NO_FEEDBACK");
        assertThat(intake.owners(account - 1, 1)).doesNotContain(account);
    }

    private void assertExpired(String request, UUID id, String... records) {
        assertThat(attempts.control(account, MentorRequest.Kind.REVIEW, LIMIT))
                .as(request)
                .isOne();
        assertThat(row("mentor_request", id))
                .as(request)
                .containsEntry("state", "EXPIRED")
                .containsEntry("end_reason", "DEADLINE_PASSED")
                .containsEntry("work_outcome", "NOT_RUN")
                .containsEntry("advice_outcome", "NOT_RUN")
                .containsEntry("contact_outcome", "NOT_RUN")
                .containsEntry("post_outcome", null);
        assertThat(attemptEnds(id)).as(request).containsExactly("ENDED REQUEST_EXPIRED");
        assertThat(recordsOf(id)).as(request).containsExactly(records);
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

        reviewPass(false);
        assertThat(row("mentor_event", event)).containsEntry("disposition", "PENDING");

        reviewPass(true);
        assertThat(row("mentor_event", event))
                .containsEntry("disposition", "RECORDED")
                .containsEntry("reason", "EXPIRED");
        assertThat(requests(review)).isEmpty();
    }

    /**
     * V7: the control pass expires a review request whose deadline passed, queued or leased, with no outcome run. The
     * control pass of one kind leaves the other kind's requests alone.
     */
    @Test
    void shouldExpireAReviewRequestWhoseDeadlinePassedInTheControlPassOfItsKind() {
        UUID queued = opened();
        overdue(queued);
        assertThat(attempts.control(account, MentorRequest.Kind.MESSAGE, LIMIT)).isZero();
        assertThat(row("mentor_request", queued)).containsEntry("state", "OPEN");
        assertExpired("queued", queued, "PERSON SILENT NOT_WRITTEN", "WORK SILENT NOT_WRITTEN");

        UUID leased = opened();
        lease(leased, 1, "now() + interval '1 minute'");
        overdue(leased);
        assertExpired("leased", leased, "PERSON SILENT NOT_WRITTEN", "WORK SILENT NOT_WRITTEN");
    }

    /** No attempt asked the person after the change, so the end of the request asks: a private cause is no failure. */
    @ParameterizedTest
    @ValueSource(
            strings = {
                "UPDATE account SET ai_choice = 'NO_AI' WHERE id = ?",
                "UPDATE account SET status = 'BLOCKED' WHERE id = ?",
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
        assertThat(recordsOf(exhausted)).containsExactly("PERSON SILENT NOT_WRITTEN", "WORK SILENT NOT_WRITTEN");
        assertThat(notWritten("on_work")).isEqualTo(work + 1);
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
        var other = CompletableFuture.runAsync(
                () -> ownerTransaction().executeWithoutResult(status -> {
                    owner.queryForList(
                            held.equals("review")
                                    ? "SELECT 1 FROM review WHERE id = (SELECT review_id FROM mentor_request WHERE id = ?)"
                                            + " FOR UPDATE"
                                    : "SELECT 1 FROM mentor_attempt WHERE request_id = ? FOR UPDATE",
                            Integer.class,
                            request);
                    locked.countDown();
                    await(release);
                }),
                Thread::startVirtualThread);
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

    /**
     * The intake never waits, so it takes nothing while an erasure of any test holds the instance's one copy fence. This
     * thread holds that fence for a capture meanwhile: it waits for such an erasure and keeps the next one out.
     */
    private int admitted() {
        try (var _ = copies.capture()) {
            return intake.admit(account, LIMIT);
        }
    }

    /** One run of the review pass that lists this test's account alone: other tests have waiting events of their own. */
    private void reviewPass(boolean enabled) {
        var own = mock(MentorReviewIntakePass.class, delegatesTo(intake));
        doReturn(List.of(account)).when(own).owners(anyLong(), anyInt());
        var pass = new MentorReviewPass(
                new MentorReviewProperties(enabled),
                own,
                attempts,
                teamAttempts,
                mock(MentorWorkPlaceAttempts.class),
                new SimpleMeterRegistry());
        try (var _ = copies.capture()) {
            pass.run();
        }
    }

    private UUID opened() {
        Sealed review = seeds.sealed("MENTOR");
        UUID event = seeds.event(review, "now()");
        assertThat(admitted()).isOne();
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

package de.tum.cit.aet.hephaestus.mentoring.conversations.feedback;

import static de.tum.cit.aet.hephaestus.accounts.signin.oauth.VerifiedAccountClaimFixture.verifiedClaim;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.assertj.core.api.Assertions.fail;
import static org.awaitility.Awaitility.await;

import de.tum.cit.aet.hephaestus.accounts.signin.auth.VerifiedAccountAbsorption;
import de.tum.cit.aet.hephaestus.context.entities.items.ItemIndexService;
import de.tum.cit.aet.hephaestus.context.entities.items.spi.ItemKind;
import de.tum.cit.aet.hephaestus.mentoring.conversations.feedback.metrics.FeedbackMetrics;
import de.tum.cit.aet.hephaestus.mentoring.conversations.together.Sessions;
import de.tum.cit.aet.hephaestus.mentoring.conversations.together.TogetherCalls;
import de.tum.cit.aet.hephaestus.mentoring.privacy.adapter.PracticesPersonDataCatalog;
import de.tum.cit.aet.hephaestus.platform.privacy.spi.OwnerScope;
import de.tum.cit.aet.hephaestus.platform.privacy.spi.PersonIdentity;
import de.tum.cit.aet.hephaestus.platform.privacy.spi.PersonScope;
import de.tum.cit.aet.hephaestus.platform.tenancy.OrganizationJobs;
import de.tum.cit.aet.hephaestus.reviews.history.FeedbackOfChecks;
import de.tum.cit.aet.hephaestus.reviews.privacy.checks.CheckRetentionService;
import de.tum.cit.aet.hephaestus.reviews.review.spi.ReviewCompletion;
import de.tum.cit.aet.hephaestus.reviews.review.spi.ReviewEnded;
import de.tum.cit.aet.hephaestus.reviews.review.spi.ReviewStatus;
import de.tum.cit.aet.hephaestus.reviews.review.spi.ReviewStopReason;
import de.tum.cit.aet.hephaestus.reviews.runs.BoardReviewRows;
import de.tum.cit.aet.hephaestus.reviews.runs.ReviewPeopleFixtures;
import de.tum.cit.aet.hephaestus.reviews.runs.ReviewTermination;
import de.tum.cit.aet.hephaestus.testconfig.AnswerRows;
import de.tum.cit.aet.hephaestus.testconfig.HeldTransaction;
import de.tum.cit.aet.hephaestus.testconfig.MockSecurityContextUtils;
import de.tum.cit.aet.hephaestus.testconfig.PostgreSQLTestContainer;
import io.micrometer.core.instrument.MeterRegistry;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.TreeSet;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.transaction.support.TransactionTemplate;
import tools.jackson.databind.json.JsonMapper;

/**
 * What a review leaves behind about Hephaestus's feedback: one record for the work and one for each person, which says
 * that there is feedback, that it is still open, or why there is none.
 */
class ReviewFeedbackIntegrationTest extends AbstractFeedbackIntegrationTest {
    /** The review has one practice that its developer did not meet. */
    @BeforeEach
    void judgeThePractice() {
        negativeCheck();
    }

    @Autowired
    private VerifiedAccountAbsorption absorption;

    @Autowired
    private FeedbackOfChecks feedbackOfChecks;

    @Autowired
    private JsonMapper json;

    @Test
    void shouldNotRevealAPersonalDecisionWithoutAReceipt() {
        var before = SecurityContextHolder.getContext();
        try {
            SecurityContextHolder.setContext(MockSecurityContextUtils.createSecurityContext(
                    Long.toString(developerId), new String[0], "review-reader"));
            long ws = workspace.getId();
            var ids = List.of(reviewId);
            var missing = json.writeValueAsString(
                    feedbackOfChecks.afterReviews(ws, ids, true).get(reviewId));
            record(reviewId, developerId, "FEEDBACK", null);
            var decision = Objects.requireNonNull(
                    feedbackOfChecks.afterReviews(ws, ids, true).get(reviewId));
            assertThat(json.writeValueAsString(decision)).isEqualTo(missing);
        } finally {
            SecurityContextHolder.setContext(before);
        }
    }

    private static final String REFUSES = "ck_test_refuses_review_feedback";

    @Autowired
    private ItemIndexService itemLocks;

    @Autowired
    private ReviewEnded ended;

    @Autowired
    private ReviewTermination reviews;

    @Autowired
    private PracticesPersonDataCatalog personData;

    @Autowired
    private MeterRegistry registry;

    @Autowired
    private OwnerScope owners;

    @Autowired
    private TogetherCalls together;

    @Autowired
    private CheckRetentionService retention;

    /** The records are workspace rows, which the application's role reads only for a bound workspace. */
    private final JdbcTemplate owner = PostgreSQLTestContainer.ownerJdbc();

    @ParameterizedTest
    @CsvSource({
        "true,  COMPLETE,  ,                    SILENT:NOTHING_TO_SAY,      OPEN",
        "true,  PARTIAL,   EXECUTION_INCOMPLETE, SILENT:NO_FEEDBACK, OPEN",
        "false, PARTIAL,   EXECUTION_INCOMPLETE, SILENT:REVIEW_NOT_FINISHED, SILENT:REVIEW_NOT_FINISHED",
        "true,  PARTIAL,   EVIDENCE_TOO_LARGE, SILENT:NO_FEEDBACK, OPEN",
        "false, PARTIAL,   EVIDENCE_TOO_LARGE, SILENT:REVIEW_NOT_FINISHED, SILENT:REVIEW_NOT_FINISHED",
        "true,  PARTIAL,   REPLACED,             SILENT:NEWER_REVIEW, SILENT:NEWER_REVIEW",
        "true,  PARTIAL,   SOURCES_MOVED,        SILENT:WORK_CHANGED, SILENT:WORK_CHANGED",
        "false, FAILED,    EXECUTION_FAILED,     SILENT:REVIEW_NOT_FINISHED, SILENT:REVIEW_NOT_FINISHED",
        "false, CANCELLED, REPLACED,             SILENT:NEWER_REVIEW,        SILENT:NEWER_REVIEW",
        "false, CANCELLED, SOURCES_MOVED,        SILENT:WORK_CHANGED,        SILENT:WORK_CHANGED",
        "false, CANCELLED, CANCELLED,            SILENT:NO_FEEDBACK,         SILENT:NO_FEEDBACK",
        "false, PARTIAL,   READINESS_REFUSED,    SILENT:NO_FEEDBACK,         SILENT:NO_FEEDBACK",
        "false, PARTIAL,   COMPOSITION_UNCONFIRMED, SILENT:NO_FEEDBACK,     SILENT:NO_FEEDBACK",
        "false, CANCELLED, BOARD_REVIEWS_OFF, SILENT:NO_FEEDBACK,    SILENT:NO_FEEDBACK",
        "false, CANCELLED, STALE_ROLLOUT_REVISION, SILENT:NO_FEEDBACK,   SILENT:NO_FEEDBACK",
        "false, CANCELLED, PRACTICES_DISABLED,   SILENT:REVIEW_NOT_FINISHED, SILENT:REVIEW_NOT_FINISHED",
        "false, CANCELLED, PERSON_DATA_ERASED,   SILENT:NO_FEEDBACK,     SILENT:NO_FEEDBACK"
    })
    void shouldRecordOnceHowAReviewWithoutFeedbackEnded(
            boolean completedAndSealed,
            ReviewStatus status,
            @Nullable ReviewStopReason reason,
            String person,
            String work) {
        tell(end(status, reason, completedAndSealed, Set.of(), developerId));
        var first = changes();
        tell(end(status, reason, completedAndSealed, Set.of(), developerId));

        assertThat(ofPerson(developerId)).containsExactly(person);
        assertThat(ofWork()).containsExactly(work);
        assertThat(changes()).as("the same end told again changes nothing").isEqualTo(first);
    }

    /** A session that said something on the work recorded it while the review ran. The end keeps that record. */
    @Test
    void shouldKeepTheFeedbackOnTheWorkAndRecordNoneToThePerson() {
        aboutTheDeveloper();
        owner.update(
                "INSERT INTO review_feedback(id, workspace_id, review_id, audience, state)"
                        + " VALUES (gen_random_uuid(), ?, ?, 'WORK', 'FEEDBACK')",
                workspace.getId(),
                reviewId);

        complete();

        assertThat(ofWork()).containsExactly("FEEDBACK");
        assertThat(ofPerson(developerId)).containsExactly("SILENT:NO_FEEDBACK");
    }

    /** Nothing is written on an issue, so whoever reads it never learns that a private text failed. */
    @Test
    void shouldEndTheRecordOfAnIssueAtOnce() {
        tell(new ReviewEnded.End(
                workspace.getId(),
                reviewId,
                itemId,
                false,
                new ItemKind("github.issue"),
                ReviewStatus.PARTIAL,
                ReviewStopReason.COMPOSITION_UNCONFIRMED,
                false,
                new TreeSet<>(List.of(developerId)),
                Set.of(developerId),
                false,
                null));

        assertThat(ofPerson(developerId)).containsExactly("SILENT:NOT_WRITTEN");
        assertThat(ofWork()).containsExactly("SILENT:NO_FEEDBACK");
    }

    @Test
    void shouldTellOnlyThePersonWithAnUnmetPracticeThatAReviewOfEarlierWorkGivesNoFeedback() {
        long colleague = anotherMember("Colleague who met the practice");
        fixtureRows.update(
                "UPDATE review SET origin='BACKFILL' WHERE workspace_id=? AND id=?", workspace.getId(), reviewId);
        tell(new ReviewEnded.End(
                workspace.getId(),
                reviewId,
                itemId,
                false,
                new ItemKind("github.pull_request"),
                ReviewStatus.COMPLETE,
                null,
                true,
                new TreeSet<>(List.of(developerId, colleague)),
                Set.of(developerId),
                true,
                null));

        assertThat(ofPerson(developerId)).containsExactly("SILENT:CHECKS_ONLY");
        assertThat(ofPerson(colleague)).containsExactly("SILENT:NOTHING_TO_SAY");
        assertThat(ofWork()).containsExactly("SILENT:NO_FEEDBACK");
    }

    /** The session of the work failed each time. The record does not wait for ever. */
    @Test
    void shouldEndTheRecordOfTheWorkWhenItsSessionGivesUp() {
        tell(end(ReviewStatus.COMPLETE, null, Set.of(), developerId));
        assertThat(ofWork()).containsExactly("OPEN");

        together.unfinished(workspace.getId(), Sessions.shared(itemId), "failed", List.of());

        assertThat(ofWork()).containsExactly("SILENT:NOT_WRITTEN");
    }

    /** A record on the work that said why nothing was written would tell every reader that a practice was not met. */
    @Test
    void shouldLookTheSameToAReaderOfTheWorkWhenAPracticeWasNotMetAsWhenEverythingWasMet() {
        tell(end(ReviewStatus.COMPLETE, null, Set.of(developerId), developerId));
        UUID everythingMet = anotherReview();
        inTransaction(() -> ended.reviewEnded(new ReviewEnded.End(
                workspace.getId(),
                everythingMet,
                itemId,
                false,
                new ItemKind("github.pull_request"),
                ReviewStatus.COMPLETE,
                null,
                true,
                new TreeSet<>(List.of(developerId)),
                Set.of(),
                false,
                null)));

        assertThat(ofWork()).containsExactly("OPEN").isEqualTo(ofWork(everythingMet));
    }

    /**
     * A review whose writer lost its server ends with no text and no stored failure. The person had a practice that was
     * not met, so a text for them was due. Nobody knows whether one was due on the work.
     */
    @Test
    void shouldCountALostTextOnlyForThePersonForWhomOneWasDue() {
        long met = anotherMember("Second author");
        double work = settled("on_work", "not_written");
        double page = settled("practice_page", "not_written");
        tell(end(
                ReviewStatus.PARTIAL, ReviewStopReason.COMPOSITION_UNCONFIRMED, Set.of(developerId), developerId, met));

        assertThat(ofPerson(developerId)).containsExactly("SILENT:NOT_WRITTEN");
        assertThat(ofPerson(met)).containsExactly("SILENT:NO_FEEDBACK");
        assertThat(ofWork()).containsExactly("SILENT:NO_FEEDBACK");
        assertThat(settled("practice_page", "not_written")).isEqualTo(page + 1);
        assertThat(settled("on_work", "not_written")).isEqualTo(work);
    }

    /** An account that is gone, or one that an erasure holds, must not stop the end of a review. */
    @Test
    void shouldEndWithoutARecordForAnAccountThatIsGoneOrBeingErased() {
        long gone = Long.MAX_VALUE;
        tell(end(ReviewStatus.COMPLETE, null, Set.of(), gone));
        assertThat(ofPerson(gone)).isEmpty();
        assertThat(ofWork()).containsExactly("OPEN");

        long erased = anotherMember("Leaving author");
        jdbc.update("UPDATE account SET status = 'DELETING' WHERE id = ?", erased);
        UUID second = anotherReview();
        inTransaction(() -> ended.reviewEnded(new ReviewEnded.End(
                workspace.getId(),
                second,
                itemId,
                false,
                new ItemKind("github.pull_request"),
                ReviewStatus.COMPLETE,
                null,
                true,
                new TreeSet<>(List.of(developerId, erased)),
                Set.of(),
                false,
                null)));
        assertThat(owner.queryForList(
                        "SELECT audience || coalesce(':' || account_id, '') FROM review_feedback WHERE review_id = ?",
                        String.class,
                        second))
                .containsExactlyInAnyOrder("WORK", "PERSON:" + developerId);
    }

    @Test
    void shouldEndAReviewThatNamesNobody() {
        aboutTheDeveloper();
        owner.update("DELETE FROM review_person WHERE review_id = ?", reviewId);

        complete();

        assertThat(ofWork()).hasSize(1);
        assertThat(owner.queryForObject(
                        "SELECT count(*) FROM review_feedback WHERE review_id = ? AND audience <> 'WORK'",
                        Long.class,
                        reviewId))
                .isZero();
    }

    /**
     * The record is written in the transaction that ends the review: when it cannot be written, the review stays open
     * and the next try ends it.
     */
    @Test
    void shouldRollTheEndBackWhenTheRecordCannotBeWrittenAndEndItOnTheNextTry() {
        aboutTheDeveloper();
        owner.execute("ALTER TABLE review_feedback ADD CONSTRAINT " + REFUSES + " CHECK (review_id <> '" + reviewId
                + "' OR audience <> 'WORK')");
        try {
            assertThatThrownBy(this::complete).isInstanceOf(DataIntegrityViolationException.class);
            assertThat(status(reviewId)).isEqualTo("RUNNING");
            assertThat(ofPerson(developerId)).isEmpty();
        } finally {
            owner.execute("ALTER TABLE review_feedback DROP CONSTRAINT IF EXISTS " + REFUSES);
        }

        complete();

        assertThat(status(reviewId)).isEqualTo("COMPLETE");
        assertThat(ofPerson(developerId)).containsExactly("SILENT:NO_FEEDBACK");
        assertThat(ofWork()).containsExactly("OPEN");
    }

    @Test
    void shouldEndAReviewWithoutAnItemVersion() {
        aboutTheDeveloper();
        jdbc.update("UPDATE review SET item_version = NULL WHERE id = ?", reviewId);

        complete();

        assertThat(ofPerson(developerId)).containsExactly("SILENT:NO_FEEDBACK");
        assertThat(ofWork()).containsExactly("OPEN");
    }

    @Test
    void shouldWaitForTheItemBeforeRecordingTheEndOfAReview() throws Exception {
        aboutTheDeveloper();

        inOrder(
                () -> itemLocks.lock(workspace.getId(), itemId),
                () -> reviews.complete(workspace.getId(), reviewId, completion()));

        assertThat(status(reviewId)).isEqualTo("COMPLETE");
        assertThat(ofWork()).containsExactly("OPEN");
    }

    @Test
    void shouldEndTwoReviewsOfTheSameWorkAtOnce() throws Exception {
        aboutTheDeveloper();
        UUID second = anotherReview();

        inOrder(
                () -> reviews.complete(workspace.getId(), reviewId, completion()),
                () -> reviews.complete(workspace.getId(), second, completion()));

        assertThat(ofWork()).containsExactly("OPEN");
        assertThat(owner.queryForList(
                        "SELECT state FROM review_feedback WHERE review_id = ? AND audience = 'WORK'",
                        String.class,
                        second))
                .containsExactly("OPEN");
    }

    @Test
    void shouldCountOnlyThePersonsRecordsOnEachErasure() {
        var scope = new PersonScope(developerId, List.of(), List.of());
        var contributor = personData.contributors().stream()
                .filter(store -> store.store().equals("review_feedback"))
                .findFirst()
                .orElseThrow();
        long other = anotherMember("Another author");
        record(reviewId, developerId, "FEEDBACK", null);
        record(reviewId, other, "SILENT", "NO_FEEDBACK");
        UUID boardReview = anotherReview();
        var rows = new BoardReviewRows(JdbcClient.create(jdbc));
        rows.asBoardReview(boardReview);
        jdbc.update("UPDATE review SET admitted_at=now() WHERE id=?", boardReview);
        owner.update("""
                INSERT INTO review_feedback(id, workspace_id, review_id, audience, state)
                VALUES (gen_random_uuid(), ?, ?, 'WORK', 'FEEDBACK'), (gen_random_uuid(), ?, ?, 'BOARD', 'OPEN')
                """, workspace.getId(), reviewId, workspace.getId(), boardReview);
        var before = owner.queryForList("""
                SELECT id, state, changed_at FROM review_feedback WHERE workspace_id = ? AND account_id IS NULL ORDER BY id
                """, workspace.getId());
        assertThat(before).hasSize(2);

        inTransaction(() -> {
            owners.ofJob(developerId);
            var selection = contributor.select(scope);
            assertThat(contributor.erase(selection, scope)).isOne();
            assertThat(contributor.erase(selection, scope)).isZero();
        });

        assertThat(ofPerson(developerId)).isEmpty();
        assertThat(ofPerson(other)).containsExactly("SILENT:NO_FEEDBACK");
        assertThat(owner.queryForList("""
                SELECT id, state, changed_at FROM review_feedback WHERE workspace_id = ? AND account_id IS NULL ORDER BY id
                """, workspace.getId())).isEqualTo(before);
    }

    @Test
    void shouldDeleteAPersonsRecordWhenItsRetentionEndsAndKeepTheRecordOfTheWork() {
        record(reviewId, developerId, "FEEDBACK", null);
        owner.update(
                "INSERT INTO review_feedback(id, workspace_id, review_id, audience, state)"
                        + " VALUES (gen_random_uuid(), ?, ?, 'WORK', 'FEEDBACK')",
                workspace.getId(),
                reviewId);

        retention.purgeWorkspace(workspace.getId(), Instant.now().minus(Duration.ofDays(1)));
        assertThat(ofPerson(developerId)).containsExactly("FEEDBACK");

        retention.purgeWorkspace(workspace.getId(), Instant.now().plusSeconds(1));
        assertThat(ofPerson(developerId)).isEmpty();
        assertThat(ofWork()).containsExactly("FEEDBACK");
    }

    @Test
    void shouldJoinTheRecordsOfTwoAccountsAndKeepTheStrongerOfTheTwo() {
        var identity = new PersonIdentity(
                Objects.requireNonNull(ensureGitLabProvider().getId()),
                UUID.randomUUID().toString(),
                null);
        long unclaimed = people.ensureHuman(identity, "Unclaimed author").requireAccountId();
        long claimed = developerId;
        UUID onlyUnclaimed = anotherReview();
        UUID openAndClosed = anotherReview();
        record(reviewId, claimed, "FEEDBACK", null);
        record(reviewId, unclaimed, "SILENT", "NOT_WRITTEN");
        record(onlyUnclaimed, unclaimed, "OPEN", null);
        record(openAndClosed, claimed, "OPEN", null);
        record(openAndClosed, unclaimed, "SILENT", "NEWER_REVIEW");

        absorption.absorbUnclaimed(verifiedClaim(claimed, unclaimed, identity));

        assertThat(ofPerson(reviewId, claimed)).containsExactly("FEEDBACK");
        assertThat(ofPerson(onlyUnclaimed, claimed)).containsExactly("OPEN");
        assertThat(ofPerson(openAndClosed, claimed)).containsExactly("SILENT:NEWER_REVIEW");
        assertThat(owner.queryForObject(
                        "SELECT count(*) FROM review_feedback WHERE account_id = ?", Long.class, unclaimed))
                .isZero();
    }

    private void aboutTheDeveloper() {
        jdbc.update("UPDATE review_item SET state='JUDGED' WHERE review_id=?", reviewId);
        ReviewPeopleFixtures.author(jdbc, reviewId, developerId);
        var notMet = new AnswerRows.Said(UUID.randomUUID(), UUID.randomUUID(), UUID.randomUUID(), List.of(developerId));
        fixtureSql.write(rows -> AnswerRows.store(
                JdbcClient.create(rows),
                workspace.getId(),
                reviewId,
                itemId,
                "v1",
                notMet,
                "comment",
                "1",
                "No test fails.",
                Instant.now()));
    }

    private void complete() {
        inTransaction(() -> reviews.complete(workspace.getId(), reviewId, completion()));
    }

    private static ReviewCompletion completion() {
        var now = Instant.now();
        return new ReviewCompletion(ReviewStatus.COMPLETE, null, now, now, true);
    }

    /** Another running review of the same work, with no practice. */
    private UUID anotherReview() {
        UUID review = UUID.randomUUID();
        jdbc.update(
                "INSERT INTO review(id, workspace_id, item_id,item_kind, kind, item_version, origin, status, ordered_at,"
                        + " version_kind, audience)"
                        + " VALUES (?, ?, ?,(SELECT kind FROM item WHERE id=? AND workspace_id=?), 'ITEM', 'v2', 'REQUEST', 'RUNNING', now(), 'ITEM_REVISION', 'PERSONAL')",
                review,
                workspace.getId(),
                itemId,
                itemId,
                workspace.getId());
        return review;
    }

    private ReviewEnded.End end(
            ReviewStatus status, @Nullable ReviewStopReason reason, Set<Long> notMet, Long... people) {
        return end(status, reason, status == ReviewStatus.COMPLETE, notMet, people);
    }

    private ReviewEnded.End end(
            ReviewStatus status,
            @Nullable ReviewStopReason reason,
            boolean completedAndSealed,
            Set<Long> notMet,
            Long... people) {
        return new ReviewEnded.End(
                workspace.getId(),
                reviewId,
                itemId,
                false,
                new ItemKind("github.pull_request"),
                status,
                reason,
                completedAndSealed,
                new TreeSet<>(List.of(people)),
                notMet,
                false,
                null);
    }

    private void tell(ReviewEnded.End end) {
        inTransaction(() -> ended.reviewEnded(end));
    }

    private double settled(String destination, String reason) {
        return registry.get(FeedbackMetrics.FEEDBACK_SETTLED)
                .tags("destination", destination, "state", "withheld", "reason", reason)
                .counter()
                .count();
    }

    private void record(UUID review, long account, String state, @Nullable String reason) {
        owner.update(
                "INSERT INTO review_feedback(id, workspace_id, review_id, audience, account_id, state, reason)"
                        + " VALUES (gen_random_uuid(), ?, ?, 'PERSON', ?, ?, ?)",
                workspace.getId(),
                review,
                account,
                state,
                reason);
    }

    private List<@Nullable String> ofWork() {
        return ofWork(reviewId);
    }

    private List<@Nullable String> ofWork(UUID review) {
        return owner.queryForList(
                "SELECT concat_ws(':', state, reason) FROM review_feedback WHERE review_id = ? AND audience = 'WORK'",
                String.class,
                review);
    }

    private List<@Nullable String> ofPerson(long account) {
        return ofPerson(reviewId, account);
    }

    private List<@Nullable String> ofPerson(UUID review, long account) {
        return owner.queryForList(
                "SELECT concat_ws(':', state, reason) FROM review_feedback WHERE review_id = ? AND account_id = ?",
                String.class,
                review,
                account);
    }

    private List<Map<String, @Nullable Object>> changes() {
        return owner.queryForList(
                "SELECT id, changed_at FROM review_feedback WHERE review_id = ? ORDER BY id", reviewId);
    }

    private @Nullable String status(UUID review) {
        return jdbc.queryForObject("SELECT status FROM review WHERE id = ?", String.class, review);
    }

    private void inTransaction(Runnable work) {
        new TransactionTemplate(transactionManager).executeWithoutResult(status -> work.run());
    }

    /** Runs {@code second} while the open transaction of {@code first} holds its locks, then commits both. */
    private void inOrder(Runnable first, Runnable second) throws Exception {
        var holder = OrganizationJobs.workspace(workspace.getId())
                .call(() -> HeldTransaction.holdIn(new TransactionTemplate(transactionManager), jdbc, first));
        var backend = new AtomicInteger();
        var waiting = CompletableFuture.runAsync(
                OrganizationJobs.capture(() -> inTransaction(() -> {
                    backend.set(Objects.requireNonNull(jdbc.queryForObject("SELECT pg_backend_pid()", Integer.class)));
                    second.run();
                })),
                Thread::startVirtualThread);
        // Another session can wait for the first transaction too, so only the second one's own backend counts.
        holder.commitAfter(
                waiting,
                () -> await().atMost(Duration.ofSeconds(15)).until(() -> {
                    if (waiting.isDone()) {
                        waiting.get();
                        fail("The second transaction did not wait for the first.");
                    }
                    return backend.get() != 0 && holder.blocks(backend.get());
                }));
        waiting.get(30, TimeUnit.SECONDS);
    }
}

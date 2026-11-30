package de.tum.cit.aet.hephaestus.mentor.runtime;

import static org.assertj.core.api.Assertions.assertThat;

import de.tum.cit.aet.hephaestus.agent.job.RuntimeJobTestData;
import de.tum.cit.aet.hephaestus.core.auth.domain.Account;
import de.tum.cit.aet.hephaestus.core.auth.domain.AccountRepository;
import de.tum.cit.aet.hephaestus.core.auth.domain.Identity;
import de.tum.cit.aet.hephaestus.core.auth.domain.IdentityRepository;
import de.tum.cit.aet.hephaestus.integration.core.connection.IdentityProvider;
import de.tum.cit.aet.hephaestus.integration.core.connection.IdentityProviderRepository;
import de.tum.cit.aet.hephaestus.integration.core.connection.IdentityProviderType;
import de.tum.cit.aet.hephaestus.testconfig.BaseIntegrationTest;
import de.tum.cit.aet.hephaestus.testconfig.PostgreSQLTestContainer;
import de.tum.cit.aet.hephaestus.testconfig.WorkspaceTestFixtures;
import de.tum.cit.aet.hephaestus.workspace.WorkspaceRepository;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ThreadLocalRandom;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DataSourceTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * The review intake turns a person's sealed review into one mentor request with one queued background attempt, or
 * records why it opened none; the control pass ends a review request that ran out of time or claims (RV3 § 3, rows
 * V1–V3, V7, V8, V11, V12, V31 and V69, personal scope).
 */
class MentorReviewIntakeIntegrationTest extends BaseIntegrationTest {
    private static final String DIGEST = "a".repeat(64);
    private static final int LIMIT = 20;

    @Autowired
    private MentorReviewIntakePass intake;

    @Autowired
    private MentorAttempts attempts;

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

    private long account;
    private long workspace;

    @BeforeEach
    void setUp() {
        account = linkedAccount();
        owner.update(
                "UPDATE account SET status = 'ACTIVE', ai_choice = 'CLOUD', ai_choice_at = now(),"
                        + " feedback_delivery_enabled = true WHERE id = ?",
                account);
        workspace = Objects.requireNonNull(workspaces
                .saveAndFlush(WorkspaceTestFixtures.activeWorkspace("mentor-intake-" + UUID.randomUUID()))
                .getId());
        owner.update(
                "INSERT INTO membership (workspace_id, account_id, role, role_source) VALUES (?, ?, 'MEMBER', 'PERSON')",
                workspace,
                account);
    }

    /** V1: the event opens request v1 of its review with one queued background attempt, due by the seal plus 2 h. */
    @Test
    void shouldOpenOneReviewRequestWithOneQueuedBackgroundAttemptForAPendingEvent() {
        UUID event = event(sealed("MENTOR"), "now()");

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
        Sealed review = sealed("MENTOR");
        event(review, "now()");
        assertThat(intake.admit(account, LIMIT)).isOne();

        assertThat(intake.admit(account, LIMIT)).isZero();

        assertThat(requests(review)).hasSize(1);
        assertThat(attemptCount(review)).isOne();
    }

    /** V2: a second pass never waits for the first; it skips the held owner row or the held event, and writes nothing. */
    @ParameterizedTest
    @ValueSource(strings = {"mentor_owner", "mentor_event"})
    void shouldSkipWithoutWaitingWhileAnotherPassHoldsTheOwnerOrTheEvent(String held) throws Exception {
        Sealed review = sealed("MENTOR");
        UUID event = event(review, "now()");
        // The owner row exists from the first pass of any of the account's reviews.
        owner.update(
                "INSERT INTO mentor_owner(account_id, created_at) VALUES (?, now()) ON CONFLICT DO NOTHING", account);
        var locked = new CountDownLatch(1);
        var release = new CountDownLatch(1);
        var other = CompletableFuture.runAsync(() -> ownerTransaction().executeWithoutResult(status -> {
            owner.queryForList("SELECT 1 FROM " + held + " WHERE account_id = ? FOR UPDATE", Integer.class, account);
            locked.countDown();
            await(release);
        }));
        locked.await();

        try {
            assertThat(intake.admit(account, LIMIT)).isZero();
            assertThat(row("mentor_event", event)).containsEntry("disposition", "PENDING");
            assertThat(requests(review)).isEmpty();
        } finally {
            release.countDown();
            other.join();
        }

        assertThat(intake.admit(account, LIMIT)).isOne();
        assertThat(requests(review)).hasSize(1);
    }

    /** V3: a review that is not pinned to the mentor opens nothing. */
    @Test
    void shouldRecordAMismatchWhenTheReviewIsNotPinnedToTheMentor() {
        Sealed review = sealed("WORK_PLACE");
        UUID event = event(review, "now()");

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
        Sealed review = sealed("MENTOR");
        UUID event = event(review, "now()");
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
        Sealed review = sealed("MENTOR");
        UUID event = event(review, "now()");
        job(review.review(), "c".repeat(64));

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
    @ValueSource(
            strings = {
                "feedback_delivery_enabled = false",
                "ai_choice = NULL, ai_choice_at = NULL",
                "ai_choice = 'NO_AI'",
                "status = 'UNCLAIMED'"
            })
    void shouldRecordAnAuthorWhoDoesNotConsent(String change) {
        Sealed review = sealed("MENTOR");
        UUID event = event(review, "now()");
        owner.update("UPDATE account SET " + change + " WHERE id = ?", account);

        assertThat(intake.admit(account, LIMIT)).isOne();

        assertThat(row("mentor_event", event))
                .containsEntry("disposition", "RECORDED")
                .containsEntry("reason", "AUTHOR_NOT_CONSENTING");
        assertThat(requests(review)).isEmpty();
    }

    /** V11: an author who left the workspace or is hidden in it before intake gets no request. */
    @ParameterizedTest
    @ValueSource(strings = {"left_at = now()", "hidden = true"})
    void shouldRecordAnAuthorWhoIsNoCurrentVisibleMember(String change) {
        Sealed review = sealed("MENTOR");
        UUID event = event(review, "now()");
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
        Sealed review = sealed("MENTOR");
        UUID event = event(review, "now()");
        owner.update("UPDATE account SET status = ? WHERE id = ?", status, account);

        assertThat(intake.admit(account, LIMIT)).isOne();

        assertThat(row("mentor_event", event)).containsEntry("reason", "OWNER_REFUSED");
        assertThat(requests(review)).isEmpty();
        assertThat(owner.queryForObject("SELECT count(*) FROM mentor_owner WHERE account_id = ?", Long.class, account))
                .isZero();
    }

    /** V31: while the flag is off the pass does nothing; on enable, an event past its deadline opens no late work. */
    @Test
    void shouldDoNothingWhileTheFlagIsOffAndRecordAnExpiredEventOnceItIsOn() {
        Sealed review = sealed("MENTOR");
        UUID event = event(review, "now() - interval '3 hours'");

        new MentorReviewPass(new MentorReviewProperties(false), intake, attempts).run();
        assertThat(row("mentor_event", event)).containsEntry("disposition", "PENDING");

        new MentorReviewPass(new MentorReviewProperties(true), intake, attempts).run();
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
        Sealed review = sealed("MENTOR");
        UUID event = event(review, "now()");
        assertThat(intake.owners(account - 1, 1)).containsExactly(account);

        assertThat(intake.admit(account, LIMIT)).isOne();
        assertThat(intake.owners(account - 1, 1)).containsExactly(account);

        overdue((UUID) Objects.requireNonNull(row("mentor_event", event).get("request_id")));
        assertThat(attempts.control(account, MentorRequest.Kind.REVIEW, LIMIT)).isOne();
        assertThat(intake.owners(account - 1, 1)).doesNotContain(account);
    }

    private UUID opened() {
        Sealed review = sealed("MENTOR");
        UUID event = event(review, "now()");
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

    /** A pull request review that the seal pinned to {@code producer}, with the job that sealed it. */
    private Sealed sealed(String producer) {
        Long item = owner.queryForObject(
                """
                INSERT INTO item(workspace_id, kind, source_id, created_at) VALUES (?, 'scm.pull_request', ?, now())
                RETURNING id
                """, Long.class, workspace, ThreadLocalRandom.current().nextLong(1, Long.MAX_VALUE));
        UUID review = UUID.randomUUID();
        owner.update("""
                INSERT INTO review(id, workspace_id, item_id, kind, item_version, origin, ordered_at, feedback_producer,
                    version_kind, audience)
                VALUES (?, ?, ?, 'ITEM', 'v1', 'REQUEST', now(), ?, 'ITEM_REVISION', 'PERSONAL')
                """, review, workspace, item, producer);
        return new Sealed(review, job(review, DIGEST));
    }

    private UUID job(UUID review, String digest) {
        UUID job = UUID.randomUUID();
        owner.update(
                """
                INSERT INTO review_job(id, review_id, workspace_id, status, run_id, processing_status, trace_id, input,
                    config_snapshot, submitted_at, started_at, completed_at, admission_attempt, admission_digest)
                VALUES (?, ?, ?, 'COMPLETED', ?, 'DONE', 'trace', '{}'::jsonb, '{}'::jsonb, now(), now(), now(), 0, ?)
                """,
                job,
                review,
                workspace,
                RuntimeJobTestData.insertRun(owner, workspace, review, "COMPLETED", 0),
                digest);
        return job;
    }

    /** The event that the seal writes, as {@code MentorReviewSealedIntake} writes it. */
    private UUID event(Sealed review, String sealedAt) {
        UUID event = UUID.randomUUID();
        owner.update("""
                INSERT INTO mentor_event(id, account_id, kind, disposition, workspace_id, review_id, job_id,
                    admission_digest, occurred_at, received_at)
                VALUES (?, ?, 'REVIEW_SEALED', 'PENDING', ?, ?, ?, ?, %s, now())
                """.formatted(sealedAt), event, account, workspace, review.review(), review.job(), DIGEST);
        return event;
    }

    /** The write fence admits an account with a linked identity only. */
    private long linkedAccount() {
        Account saved = accounts.saveAndFlush(new Account("Mentor review author"));
        IdentityProvider github = providers
                .findByTypeAndServerUrl(IdentityProviderType.GITHUB, "https://github.com")
                .orElseGet(
                        () -> providers.save(new IdentityProvider(IdentityProviderType.GITHUB, "https://github.com")));
        Identity identity = new Identity();
        identity.setAccount(saved);
        identity.setProviderId(Objects.requireNonNull(github.getId()));
        identity.setProviderUserKey("mentor-review-author-" + saved.getId());
        identities.saveAndFlush(identity);
        return Objects.requireNonNull(saved.getId());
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

    private record Sealed(UUID review, UUID job) {}
}

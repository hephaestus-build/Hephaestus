package de.tum.cit.aet.hephaestus.mentor.runtime;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.within;

import de.tum.cit.aet.hephaestus.accounts.auth.domain.AccountRepository;
import de.tum.cit.aet.hephaestus.accounts.auth.domain.IdentityRepository;
import de.tum.cit.aet.hephaestus.accounts.identity.IdentityProviderRepository;
import de.tum.cit.aet.hephaestus.mentor.metrics.MentorMetrics;
import de.tum.cit.aet.hephaestus.mentor.runtime.MentorReviewFixture.Sealed;
import de.tum.cit.aet.hephaestus.platform.logging.LogCapture;
import de.tum.cit.aet.hephaestus.testconfig.BaseIntegrationTest;
import de.tum.cit.aet.hephaestus.testconfig.PostgreSQLTestContainer;
import de.tum.cit.aet.hephaestus.workspaces.WorkspaceRepository;
import io.micrometer.core.instrument.MeterRegistry;
import java.util.Objects;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.JdbcTemplate;

/**
 * What an operator sees of the mentor's review work (C3): where the intake puts each sealed review, how a review
 * request ends, and how long review work has waited, from the rows that the intake and the control pass write. Each
 * count is asserted as the change that one step makes, because the context holds the counts of other tests. An age
 * is asserted as an exact value in a fixture with no other waiting work, because the oldest work of any test would
 * otherwise set it.
 */
class MentorReviewSignalsIntegrationTest extends BaseIntegrationTest {
    private static final int LIMIT = 20;
    /** The seconds that a step of a test may take between the seed and the read. */
    private static final double STEP = 30.0;

    @Autowired
    private MentorReviewSignals signals;

    @Autowired
    private MentorReviewIntakePass intake;

    @Autowired
    private MentorAttempts attempts;

    @Autowired
    private MentorWorkPlaceAttempts places;

    @Autowired
    private MentorReviewWaiting waiting;

    @Autowired
    private MentorReviewWaitingRepository waitingRows;

    @Autowired
    private MeterRegistry registry;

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

    @BeforeEach
    void setUp() {
        // The oldest work of any account sets the age: leave no earlier test's pending event or queued attempt. An
        // event names its request, and a request names no event by key, so the events go first. The attempts follow
        // their request.
        owner.update("DELETE FROM mentor_event");
        owner.update("DELETE FROM mentor_request");
        seeds = MentorReviewFixture.member(owner, workspaces, accounts, identities, providers);
        account = seeds.account();
    }

    @Test
    void shouldCountAnEventThatOpenedARequestAndLogItWithIdsOnly() {
        Sealed review = seeds.sealed("MENTOR");
        seeds.event(review, "now()");
        double before = taken("opened", "none");

        try (var logs = new LogCapture(MentorReviewSignals.class)) {
            assertThat(intake.admit(account, LIMIT)).isOne();

            var events = logs.events("mentoring.review.event.taken");
            assertThat(events).hasSize(1);
            assertThat(events.getFirst())
                    .containsEntry("workspace.id", Long.toString(seeds.workspace()))
                    .containsEntry("review.id", review.review().toString())
                    .containsEntry("job.id", review.job().toString())
                    .containsEntry("mentor.event.disposition", "opened")
                    .containsEntry("mentor.event.reason", "none")
                    .hasSize(6);
        }

        assertThat(taken("opened", "none") - before).isEqualTo(1);
    }

    @Test
    void shouldCountAnEventThatTheIntakeRecordedByItsReason() {
        seeds.event(seeds.sealed("WORK_PLACE"), "now()");
        double before = taken("recorded", "event_mismatch");
        double opened = taken("opened", "none");

        assertThat(intake.admit(account, LIMIT)).isOne();

        assertThat(taken("recorded", "event_mismatch") - before).isEqualTo(1);
        assertThat(taken("opened", "none")).as("no request opened").isEqualTo(opened);
    }

    /** ADR 0125 decision 1: a record that names a review never tells the person's AI choice. The counters keep it. */
    @Test
    void shouldLogAnEventOfAPersonWhoRefusesAiWithoutTheirChoice() {
        seeds.event(seeds.sealed("MENTOR"), "now()");
        owner.update("UPDATE account SET ai_choice='NO_AI',ai_choice_at=now() WHERE id=?", account);
        double before = taken("recorded", "author_not_consenting");

        try (var logs = new LogCapture(MentorReviewSignals.class)) {
            assertThat(intake.admit(account, LIMIT)).isOne();

            assertThat(logs.events("mentoring.review.event.taken"))
                    .singleElement()
                    .satisfies(fields -> assertThat(fields).containsEntry("mentor.event.reason", "owner_refused"));
        }

        assertThat(taken("recorded", "author_not_consenting") - before).isEqualTo(1);
    }

    @Test
    void shouldLogTheEndOfARequestOfAPersonWhoRefusesAiWithoutTheirChoice() {
        double before = ended("failed", "consent_changed", "not_run");

        try (var logs = new LogCapture(MentorReviewSignals.class)) {
            signals.requestEnded(
                    account,
                    UUID.randomUUID(),
                    MentorRequest.State.FAILED,
                    MentorRequest.EndReason.CONSENT_CHANGED,
                    null);

            assertThat(logs.events("mentoring.review.request.ended"))
                    .singleElement()
                    .satisfies(fields ->
                            assertThat(fields).containsEntry("mentor.request.end_reason", "authorization_changed"));
        }

        assertThat(ended("failed", "consent_changed", "not_run") - before).isEqualTo(1);
    }

    /** A request that no runner decided ends at its deadline with no outcome run. It is a failure, not silence. */
    @Test
    void shouldCountAnExpiredReviewRequestWithItsNotRunOutcomeAndLogItWithIdsOnly() {
        Sealed review = seeds.sealed("MENTOR");
        UUID event = seeds.event(review, "now()");
        assertThat(intake.admit(account, LIMIT)).isOne();
        UUID request = Objects.requireNonNull(
                owner.queryForObject("SELECT request_id FROM mentor_event WHERE id = ?", UUID.class, event));
        owner.update("UPDATE mentor_request SET deadline = now() - interval '1 second' WHERE id = ?", request);
        owner.update("UPDATE mentor_attempt SET deadline = now() - interval '1 second' WHERE request_id = ?", request);
        double before = ended("expired", "deadline_passed", "not_run");

        try (var logs = new LogCapture(MentorReviewSignals.class)) {
            assertThat(attempts.control(account, MentorRequest.Kind.REVIEW, LIMIT))
                    .isOne();

            var events = logs.events("mentoring.review.request.ended");
            assertThat(events).hasSize(1);
            assertThat(events.getFirst())
                    .containsEntry("workspace.id", Long.toString(seeds.workspace()))
                    .containsEntry("review.id", review.review().toString())
                    .containsEntry("job.id", review.job().toString())
                    .containsEntry("mentor.request.state", "expired")
                    .containsEntry("mentor.request.end_reason", "deadline_passed")
                    .containsEntry("mentor.request.work", "not_run")
                    .containsEntry("mentor.request.advice", "not_run")
                    .containsEntry("mentor.request.contact", "not_run")
                    .hasSize(9);
        }

        assertThat(ended("expired", "deadline_passed", "not_run") - before).isEqualTo(1);
        assertThat(owner.queryForObject("SELECT work_outcome FROM mentor_request WHERE id = ?", String.class, request))
                .isEqualTo("NOT_RUN");
    }

    @Test
    void shouldReportTheAgeOfTheOldestSealedReviewThatTheIntakeHasNotOpened() {
        seeds.event(seeds.sealed("MENTOR"), "now() - interval '45 minutes'");

        waiting.sample();

        assertThat(waited("event")).isCloseTo(45 * 60.0, within(STEP));
        assertThat(waited("attempt")).as("no attempt waits").isZero();
    }

    @Test
    void shouldReportTheAgeOfTheOldestDueAttemptThatNoRunnerClaimed() {
        seeds.event(seeds.sealed("MENTOR"), "now()");
        assertThat(intake.admit(account, LIMIT)).isOne();
        owner.update(
                "UPDATE mentor_attempt SET due_at = now() - interval '50 minutes'"
                        + " WHERE account_id = ? AND state = 'QUEUED'",
                account);

        waiting.sample();

        assertThat(waited("attempt")).isCloseTo(50 * 60.0, within(STEP));
        assertThat(waited("event")).as("the intake opened the event").isZero();
    }

    @Test
    void shouldListTheNextAccountWhileTheFirstWorkspaceIsPaused() {
        admitted();
        var next = MentorReviewFixture.member(owner, workspaces, accounts, identities, providers);
        next.event(next.sealed("MENTOR"), "now()");
        assertThat(intake.admit(next.account(), LIMIT)).isOne();

        owner.update("UPDATE workspace SET status = 'SUSPENDED' WHERE id = ?", seeds.workspace());
        assertThat(intake.due(1)).containsExactly(next.account());

        owner.update("UPDATE workspace SET status = 'ACTIVE' WHERE id = ?", seeds.workspace());
        assertThat(intake.due(1)).containsExactly(account);
    }

    @Test
    void shouldListTheNextWorkPlaceWhileTheFirstWorkspaceIsPaused() {
        var first = seeds.placeEvent(seeds.sealed("WORK_PLACE"));
        assertThat(places.admit(first, LIMIT)).isOne();
        var next = MentorReviewFixture.member(owner, workspaces, accounts, identities, providers);
        var second = next.placeEvent(next.sealed("WORK_PLACE"));
        assertThat(places.admit(second, LIMIT)).isOne();

        owner.update("UPDATE workspace SET status = 'SUSPENDED' WHERE id = ?", seeds.workspace());
        assertThat(places.due(1)).containsExactly(second);

        owner.update("UPDATE workspace SET status = 'ACTIVE' WHERE id = ?", seeds.workspace());
        assertThat(places.due(1)).containsExactly(first);
    }

    @Test
    void shouldCountWaitingEventsAndAttemptsOnlyWhileTheWorkspaceIsActive() {
        admitted();
        owner.update("UPDATE mentor_attempt SET due_at = now() - interval '50 minutes' WHERE account_id = ?", account);
        seeds.event(seeds.sealed("MENTOR"), "now() - interval '45 minutes'");
        owner.update("UPDATE workspace SET status = 'SUSPENDED' WHERE id = ?", seeds.workspace());

        assertThat(oldest("event")).isZero();
        assertThat(oldest("attempt")).isZero();

        owner.update("UPDATE workspace SET status = 'ACTIVE' WHERE id = ?", seeds.workspace());
        assertThat(oldest("event")).isCloseTo(45 * 60.0, within(STEP));
        assertThat(oldest("attempt")).isCloseTo(50 * 60.0, within(STEP));
    }

    @Test
    void shouldReportZeroForBothStagesWhenNothingWaits() {
        waiting.sample();

        assertThat(waited("event")).isZero();
        assertThat(waited("attempt")).isZero();
    }

    @Test
    void shouldNotCountAReviewThatTheIntakeAlreadyOpenedInTheEventAge() {
        seeds.event(seeds.sealed("MENTOR"), "now() - interval '45 minutes'");
        assertThat(intake.admit(account, LIMIT)).isOne();

        waiting.sample();

        assertThat(waited("event")).isZero();
    }

    /**
     * The next tests read the function's own value, with no clamp at zero: a filter that the function loses then shows
     * as an age that it should not give, and each test names the filter that it holds.
     */
    @Test
    void shouldNotCountAnEventThatIsNotPending() {
        seeds.event(seeds.sealed("MENTOR"), "now() - interval '45 minutes'");
        assertThat(intake.admit(account, LIMIT)).isOne();
        assertThat(owner.queryForObject(
                        "SELECT count(*) FROM mentor_event WHERE account_id = ? AND disposition = 'PENDING'",
                        Long.class,
                        account))
                .as("the intake took it")
                .isZero();

        assertThat(oldest("event")).as("e.disposition = 'PENDING'").isZero();
    }

    @Test
    void shouldNotCountAnEventOfATeam() {
        UUID team = team();
        teamEvent(seeds.sealed("MENTOR"), team, "now() - interval '45 minutes'");

        assertThat(oldest("event")).as("e.owner_kind = 'PERSONAL'").isZero();
    }

    @Test
    void shouldNotCountAnAttemptThatIsNotYetDue() {
        UUID request = admitted();
        owner.update("UPDATE mentor_attempt SET due_at = now() + interval '10 minutes' WHERE request_id = ?", request);

        assertThat(oldest("attempt")).as("a.due_at <= clock_timestamp()").isZero();
    }

    @Test
    void shouldNotCountAnAttemptWhoseRequestHasEnded() {
        UUID request = admitted();
        owner.update("UPDATE mentor_attempt SET due_at = now() - interval '50 minutes' WHERE request_id = ?", request);
        owner.update(
                "UPDATE mentor_request SET state = 'FAILED', end_reason = 'NOT_ADMITTED', settled_at = now()"
                        + " WHERE id = ?",
                request);

        assertThat(oldest("attempt")).as("r.state IN ('OPEN', 'RUNNING')").isZero();
    }

    @Test
    void shouldNotCountAnAttemptThatARunnerClaimed() {
        UUID request = admitted();
        owner.update("""
                UPDATE mentor_attempt SET state = 'LEASED', claims = 1, lease_epoch = 1, lease_token = ?,
                    leased_until = now() + interval '1 hour', due_at = now() - interval '50 minutes'
                WHERE request_id = ?
                """, UUID.randomUUID(), request);

        assertThat(oldest("attempt")).as("a.state = 'QUEUED'").isZero();
    }

    @Test
    void shouldNotCountAnAttemptOfATeam() {
        teamAttempt(seeds.sealed("MENTOR"), team(), "now() - interval '50 minutes'");

        assertThat(oldest("attempt")).as("a.owner_kind = 'PERSONAL'").isZero();
    }

    @Test
    void shouldNotCountAPersonalConversationEvent() {
        UUID source = conversationSource();
        owner.update("""
                INSERT INTO mentor_event(id, account_id, binding_id, native_event_id, kind, source_id, disposition,
                    source_ref, occurred_at, received_at, owner_kind)
                VALUES (?, ?, 7, ?, 'MESSAGE', ?, 'PENDING', 'provider-event:1', now() - interval '45 minutes', now(),
                    'PERSONAL')
                """, UUID.randomUUID(), account, UUID.randomUUID().toString(), source);

        assertThat(oldest("event")).as("e.kind = 'REVIEW_SEALED'").isZero();
    }

    @Test
    void shouldNotCountAPersonalConversationAttempt() {
        UUID source = conversationSource();
        UUID request = UUID.randomUUID();
        owner.update("""
                INSERT INTO mentor_request(id, account_id, source_id, version, state, audience_transport,
                    audience_container_id, scope_account_generation, scope_reader_epoch, scope_consent_epoch,
                    scope_authority, opened_at, deadline, admitted_revision, admitted_source_ref, delivery_generation,
                    owner_kind)
                VALUES (?, ?, ?, 1, 'OPEN', 'SLACK', 'D1', 1, 1, 1, 'PERSONAL', now(), now() + interval '1 hour',
                    '1700000000.000100', 'app-message:1', 0, 'PERSONAL')
                """, request, account, source);
        owner.update("""
                INSERT INTO mentor_attempt(id, account_id, request_id, request_version, work_class, state, claims,
                    lease_epoch, due_at, deadline, created_at, owner_kind)
                VALUES (?, ?, ?, 1, 'INTERACTIVE', 'QUEUED', 0, 0, now() - interval '50 minutes',
                    now() + interval '1 hour', now(), 'PERSONAL')
                """, UUID.randomUUID(), account, request);

        assertThat(oldest("attempt")).as("r.kind = 'REVIEW'").isZero();
    }

    /** G7: a sealed review that the mentor took closes with no feedback row, and the wait is the only sign of it. */
    @Test
    void shouldShowASealedMentorReviewWithNoFeedbackRowInTheWaitingAge() {
        Sealed review = seeds.sealed("MENTOR");
        seeds.event(review, "now() - interval '40 minutes'");

        waiting.sample();

        assertThat(owner.queryForObject(
                        "SELECT count(*) FROM feedback WHERE review_id = ?", Long.class, review.review()))
                .as("no feedback row")
                .isZero();
        assertThat(waited("event")).isCloseTo(40 * 60.0, within(STEP));
    }

    /** The age that the function gives, with no clamp: negative when it counted work that is not yet due. */
    private double oldest(String stage) {
        return waitingRows.oldestWaiting().stream()
                .filter(row -> row.getStage().equals(stage))
                .findFirst()
                .orElseThrow()
                .getSeconds();
    }

    /** A sealed review that the intake opened, whose queued attempt is due now: the request's id. */
    private UUID admitted() {
        UUID event = seeds.event(seeds.sealed("MENTOR"), "now()");
        assertThat(intake.admit(account, LIMIT)).isOne();
        return Objects.requireNonNull(
                owner.queryForObject("SELECT request_id FROM mentor_event WHERE id = ?", UUID.class, event));
    }

    /** A person's Slack conversation source: the account gets its serialization row first, as its first intake would. */
    private UUID conversationSource() {
        owner.update(
                "INSERT INTO mentor_owner(account_id, created_at) VALUES (?, clock_timestamp()) ON CONFLICT DO NOTHING",
                account);
        UUID source = UUID.randomUUID();
        owner.update("""
                INSERT INTO mentor_source(id, account_id, binding_id, workspace_id, container_id, native_message_id,
                    producer, revision, state, transport, owner_kind)
                VALUES (?, ?, 7, ?, 'D1', ?, 'MENTOR', '1700000000.000100', 'LIVE', 'SLACK', 'PERSONAL')
                """, source, account, seeds.workspace(), UUID.randomUUID().toString());
        return source;
    }

    private UUID team() {
        UUID team = UUID.randomUUID();
        owner.update(
                "INSERT INTO project_team(id, workspace_id, name, created_at) VALUES (?, ?, 'Team', now())",
                team,
                seeds.workspace());
        return team;
    }

    /** The sealed review's event as a team owns it: no person, and pending. */
    private UUID teamEvent(Sealed review, UUID team, String sealedAt) {
        UUID event = UUID.randomUUID();
        owner.update(
                """
                INSERT INTO mentor_event(id, account_id, kind, disposition, workspace_id, review_id, job_id,
                    admission_digest, occurred_at, received_at, owner_kind, team_id)
                VALUES (?, NULL, 'REVIEW_SEALED', 'PENDING', ?, ?, ?, ?, %s, now(), 'TEAM', ?)
                """.formatted(sealedAt),
                event,
                seeds.workspace(),
                review.review(),
                review.job(),
                MentorReviewFixture.DIGEST,
                team);
        return event;
    }

    /** A team's open review request, with a queued attempt that fell due {@code dueAt}. */
    private UUID teamAttempt(Sealed review, UUID team, String dueAt) {
        UUID event = teamEvent(review, team, "now()");
        UUID request = UUID.randomUUID();
        owner.update("""
                INSERT INTO mentor_request(id, account_id, kind, event_id, review_id, workspace_id, version, state,
                    opened_at, deadline, owner_kind, team_id)
                VALUES (?, NULL, 'REVIEW', ?, ?, ?, 1, 'OPEN', now(), now() + interval '2 hours', 'TEAM', ?)
                """, request, event, review.review(), seeds.workspace(), team);
        owner.update("UPDATE mentor_event SET disposition = 'OPENED', request_id = ? WHERE id = ?", request, event);
        owner.update("""
                INSERT INTO mentor_attempt(id, account_id, request_id, request_version, work_class, state, claims,
                    lease_epoch, due_at, deadline, created_at, owner_kind, team_id, workspace_id)
                VALUES (?, NULL, ?, 1, 'BACKGROUND', 'QUEUED', 0, 0, %s, now() + interval '2 hours', now(), 'TEAM',
                    ?, ?)
                """.formatted(dueAt), UUID.randomUUID(), request, team, seeds.workspace());
        return request;
    }

    private double taken(String disposition, String reason) {
        return registry.counter(MentorMetrics.REVIEW_EVENT, "disposition", disposition, "reason", reason)
                .count();
    }

    private double ended(String state, String endReason, String work) {
        return registry.counter(
                        MentorMetrics.REVIEW_REQUEST_ENDED, "state", state, "end_reason", endReason, "work", work)
                .count();
    }

    private double waited(String stage) {
        return registry.get(MentorMetrics.REVIEW_WAITING)
                .tag("stage", stage)
                .gauge()
                .value();
    }
}

package de.tum.cit.aet.hephaestus.mentor.runtime;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;

import de.tum.cit.aet.hephaestus.accounts.auth.domain.AccountRepository;
import de.tum.cit.aet.hephaestus.accounts.auth.domain.IdentityRepository;
import de.tum.cit.aet.hephaestus.accounts.identity.IdentityProviderRepository;
import de.tum.cit.aet.hephaestus.accounts.privacy.spi.OwnerScope;
import de.tum.cit.aet.hephaestus.accounts.privacy.spi.PersonDataCopyFence;
import de.tum.cit.aet.hephaestus.accounts.privacy.spi.Removals;
import de.tum.cit.aet.hephaestus.mentor.runtime.MentorAttempt.WorkClass;
import de.tum.cit.aet.hephaestus.mentor.spi.FrozenRoute;
import de.tum.cit.aet.hephaestus.mentor.spi.ModelCatalog;
import de.tum.cit.aet.hephaestus.mentor.spi.OnWorkFeedback;
import de.tum.cit.aet.hephaestus.mentor.spi.PracticePageCompositions;
import de.tum.cit.aet.hephaestus.mentor.spi.ReviewRouteAdmission;
import de.tum.cit.aet.hephaestus.mentor.spi.ReviewScope;
import de.tum.cit.aet.hephaestus.mentor.spi.RouteAdmission;
import de.tum.cit.aet.hephaestus.mentor.spi.SealedReviewRef;
import de.tum.cit.aet.hephaestus.reviews.spi.ReviewKeyLock;
import de.tum.cit.aet.hephaestus.reviews.spi.TeamAiReviewCheck;
import de.tum.cit.aet.hephaestus.testconfig.BaseIntegrationTest;
import de.tum.cit.aet.hephaestus.testconfig.PostgreSQLTestContainer;
import de.tum.cit.aet.hephaestus.workspaces.WorkspaceRepository;
import de.tum.cit.aet.hephaestus.workspaces.project.spi.ProjectTeams;
import de.tum.cit.aet.hephaestus.workspaces.spi.WorkspaceLocks;
import java.time.Duration;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;
import java.util.concurrent.ThreadLocalRandom;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * A project team's review request is prepared, read and committed only while the team may have it answered (RV3 § 3,
 * team rows; the 11-30 amendment P2): the team stands, the workspace's team mentor and its team AI rule are on, and the
 * review is still the team producer's. No member's AI choice is read. Every refusal that settles the request records
 * the team's ending once. The team AI rule follows the workspace's team mentor setting, which the tests turn off. The
 * runtime is built over the real beans with a route port of the test's own, as the commit test does, so it shares the
 * application context.
 */
class MentorTeamAuthorityIntegrationTest extends BaseIntegrationTest {
    private static final Duration LEASE = Duration.ofMinutes(2);
    private static final Outcome SILENT =
            new Outcome.Reviewed(new ReviewDecision(null, null, null, ReviewOutcome.NOT_ENABLED));

    @Autowired
    private TeamSealCommit sealCommit;

    @Autowired
    private MentorAttemptBasisRecorder basisRecorder;

    @Autowired
    private MentorTeamAttemptRepository attemptRows;

    @Autowired
    private MentorReviewRepository reviewRows;

    @Autowired
    private ReviewAuthority authority;

    @Autowired
    private TeamReviewEndings endings;

    @Autowired
    private WorkspaceLocks workspaceLocks;

    @Autowired
    private PersonDataCopyFence copies;

    @Autowired
    private Removals removals;

    @Autowired
    private OwnerScope owners;

    @Autowired
    private ReviewKeyLock reviewKeys;

    @Autowired
    private TeamAiReviewCheck teamAi;

    @Autowired
    private ProjectTeams teams;

    @Autowired
    private OnWorkFeedback onWork;

    @Autowired
    private WorkspaceRepository workspaces;

    @Autowired
    private AccountRepository accounts;

    @Autowired
    private IdentityRepository identities;

    @Autowired
    private IdentityProviderRepository providers;

    @Autowired
    private PlatformTransactionManager transactions;

    @Autowired
    private MentorTeamOwnerRepository teamOwners;

    /** The table owner, which row-level security does not limit. */
    private final JdbcTemplate owner = PostgreSQLTestContainer.ownerJdbc();

    private MentorReviewFixture seeds;
    private ReviewScope.Team team;
    private FrozenRoute route;
    private UUID review;
    private UUID request;
    private RouteAdmission admission;
    private int admissions;
    private MentorTeamAttempts attempts;

    @BeforeEach
    void setUp() {
        seeds = MentorReviewFixture.member(owner, workspaces, accounts, identities, providers);
        owner.update("UPDATE workspace SET team_mentor_enabled = true WHERE id = ?", seeds.workspace());
        UUID id = UUID.randomUUID();
        owner.update(
                "INSERT INTO project_team(id, workspace_id, name, created_at) VALUES (?, ?, 'Team', now())",
                id,
                seeds.workspace());
        new TransactionTemplate(transactions).executeWithoutResult(status -> {
            owners.ofTeamJob(seeds.workspace(), id);
            var _ = teamOwners.upsert(seeds.workspace(), id);
        });
        owner.update(
                "INSERT INTO project_team_member(id, workspace_id, team_id, account_id, joined_at)"
                        + " VALUES (?, ?, ?, ?, now())",
                UUID.randomUUID(),
                seeds.workspace(),
                id,
                seeds.account());
        team = new ReviewScope.Team(seeds.workspace(), id);
        route = FrozenRoute.workspace(seeds.workspace(), ModelCatalog.WORKSPACE, 11L, 12L);
        admission = new RouteAdmission.Admitted(route);
        admissions = 0;
        ReviewRouteAdmission routes = new ReviewRouteAdmission() {
            @Override
            public RouteAdmission admitReview(ReviewScope scope, SealedReviewRef sealed) {
                admissions++;
                return admission;
            }

            @Override
            public boolean routes(ReviewScope scope, SealedReviewRef sealed, FrozenRoute frozen) {
                return true;
            }
        };
        var rules = new ReviewKindRules(
                reviewRows,
                mock(MentorWorkPlaceRepository.class),
                authority,
                routes,
                onWork,
                teamAi,
                sealCommit,
                mock(PracticePageCompositions.class));
        attempts = new MentorTeamAttempts(
                attemptRows,
                teamOwners,
                workspaceLocks,
                copies,
                owners,
                endings,
                reviewKeys,
                teamAi,
                teams,
                removals,
                List.of(rules),
                basisRecorder);
        sealTeamReview("COMPLETE");
    }

    /** P2, setting on: the team's request is prepared on the admitted route, which is frozen once. */
    @Test
    void shouldPrepareATeamReviewWhileTheWorkspacePermitsTeamAi() {
        TeamAttemptLease lease = leased();

        assertThat(prepare(lease)).isEqualTo(new PrepareResult.Prepared(route, List.of()));
        assertThat(row("mentor_attempt", lease.attemptId()))
                .containsEntry("route_payer", "WORKSPACE")
                .containsEntry("route_model_id", 11L);
        assertThat(feedback()).isEmpty();
    }

    /**
     * The seal can come before the review's job ends. While the review runs, the claim leases nothing: the attempt stays
     * queued with no claim spent and the request stays open. Once the review ends, the next claim prepares it.
     */
    @Test
    void shouldClaimNothingWhileTheTeamReviewRunsAndPrepareItOnceTheReviewEnded() {
        // A terminal review keeps its status, so the running review is a second seal; the first one is not due.
        owner.update("UPDATE mentor_attempt SET due_at = now() + interval '1 hour' WHERE request_id = ?", request);
        sealTeamReview("RUNNING");

        assertThat(claim(team, WorkClass.BACKGROUND, 1, LEASE)).isEmpty();
        assertThat(owner.queryForMap(
                        "SELECT state, claims, due_at > now() AS waits FROM mentor_attempt WHERE request_id = ?",
                        request))
                .containsEntry("state", "QUEUED")
                .containsEntry("claims", 0)
                .containsEntry("waits", true);
        assertThat(row("mentor_request", request))
                .containsEntry("state", "OPEN")
                .containsEntry("end_reason", null);
        assertThat(feedback()).isEmpty();

        owner.update("UPDATE review SET status = 'COMPLETE', completed_at = now() WHERE id = ?", review);
        owner.update("UPDATE mentor_attempt SET due_at = now() - interval '1 second' WHERE request_id = ?", request);
        TeamAttemptLease lease = leased();

        assertThat(prepare(lease)).isEqualTo(new PrepareResult.Prepared(route, List.of()));
    }

    /**
     * The team AI rule is asked only once the review has ended. A rule that is off while the review runs ends nothing,
     * so a team whose rule is on again by the time the review ends gets its review prepared.
     */
    @Test
    void shouldEndNothingWhileTheTeamReviewRunsAndTeamAiIsOff() {
        owner.update("UPDATE mentor_attempt SET due_at = now() + interval '1 hour' WHERE request_id = ?", request);
        sealTeamReview("RUNNING");
        teamAiOff();

        assertThat(claim(team, WorkClass.BACKGROUND, 1, LEASE)).isEmpty();
        assertThat(row("mentor_request", request))
                .containsEntry("state", "OPEN")
                .containsEntry("end_reason", null);
        assertThat(feedback()).isEmpty();
        assertThat(lines()).isEmpty();

        owner.update("UPDATE workspace SET team_mentor_enabled = true WHERE id = ?", seeds.workspace());
        owner.update("UPDATE review SET status = 'COMPLETE', completed_at = now() WHERE id = ?", review);
        owner.update("UPDATE mentor_attempt SET due_at = now() - interval '1 second' WHERE request_id = ?", request);

        assertThat(prepare(leased())).isEqualTo(new PrepareResult.Prepared(route, List.of()));
    }

    /** P2, the setting turns off after the claim: prepare fails the request, and the team sees only the fixed line. */
    @Test
    void shouldFailTheTeamRequestAtPrepareWhenTeamAiTurnsOffAfterTheClaim() {
        TeamAttemptLease lease = leased();
        teamAiOff();

        assertThat(prepare(lease))
                .isEqualTo(new PrepareResult.Refused(MentorAttempt.EndReason.NOT_ADMITTED, MentorRequest.State.FAILED));
        assertThat(row("mentor_request", request))
                .containsEntry("state", "FAILED")
                .containsEntry("end_reason", "TEAM_AI_NOT_PERMITTED")
                .containsEntry("post_outcome", "NOT_RUN");
        assertThat(feedback()).containsExactly("SILENT:TEAM_AI_NOT_PERMITTED");
        assertThat(lines()).hasSize(1);
        assertThat(admissions).isZero();
    }

    /**
     * #5411 A7 stage 2, as the review job's claim (stage 1): while the team AI rule refuses, a claim leases nothing, even
     * for an attempt that ran before and whose lease lapsed. The request fails as {@code TEAM_AI_NOT_PERMITTED}, no
     * model route is asked, and a replayed claim writes nothing more.
     */
    @Test
    void shouldFailATeamReviewThatTheTeamAiRuleRefusesBeforeAnyClaimEvenOnARetry() {
        owner.update(
                "UPDATE mentor_attempt SET state = 'LEASED', claims = 1, lease_epoch = 1, lease_token = ?,"
                        + " leased_until = now() - interval '1 second' WHERE request_id = ?",
                UUID.randomUUID(),
                request);
        teamAiOff();

        assertThat(claim(team, WorkClass.BACKGROUND, 1, LEASE)).isEmpty();
        assertThat(row("mentor_request", request))
                .containsEntry("state", "FAILED")
                .containsEntry("end_reason", "TEAM_AI_NOT_PERMITTED")
                .containsEntry("post_outcome", "NOT_RUN");
        assertThat(owner.queryForList(
                        "SELECT state || ':' || end_reason FROM mentor_attempt WHERE request_id = ?",
                        String.class,
                        request))
                .containsExactly("ENDED:NOT_ADMITTED");
        assertThat(feedback()).containsExactly("SILENT:TEAM_AI_NOT_PERMITTED");
        assertThat(lines()).hasSize(1);

        assertThat(claim(team, WorkClass.BACKGROUND, 1, LEASE)).isEmpty();
        assertThat(feedback()).containsExactly("SILENT:TEAM_AI_NOT_PERMITTED");
        assertThat(lines()).hasSize(1);
        assertThat(admissions).isZero();
    }

    /** P2, the setting flips off between prepare and commit: the commit ends the request, never the decision. */
    @Test
    void shouldEndTheCommitWhenTeamAiTurnsOffAfterPrepare() {
        TeamAttemptLease lease = leased();
        prepare(lease);
        teamAiOff();

        assertThat(commit(lease, SILENT))
                .isEqualTo(new CommitResult.Settled(MentorAttempt.EndReason.NOT_ADMITTED, MentorRequest.State.FAILED));
        assertThat(row("mentor_request", request)).containsEntry("end_reason", "TEAM_AI_NOT_PERMITTED");
        assertThat(feedback()).containsExactly("SILENT:TEAM_AI_NOT_PERMITTED");
        assertThat(lines()).hasSize(1);
    }

    /** A silent team decision settles the request with its post code, and the team gets the line once. */
    @Test
    void shouldSettleASilentTeamDecisionWithItsPostCodeAndOneLine() {
        TeamAttemptLease lease = leased();
        prepare(lease);

        assertThat(commit(lease, SILENT))
                .isEqualTo(new CommitResult.Settled(MentorAttempt.EndReason.ANSWERED, MentorRequest.State.ANSWERED));
        assertThat(row("mentor_request", request))
                .containsEntry("end_reason", "REVIEWED")
                .containsEntry("post_outcome", "NOT_ENABLED")
                .containsEntry("work_outcome", null);
        assertThat(feedback()).containsExactly("SILENT:NOT_ENABLED");
        assertThat(lines()).hasSize(1);
        assertThat(commit(lease, SILENT)).isEqualTo(new CommitResult.Lost());
        assertThat(lines()).hasSize(1);
    }

    /**
     * A team's review routes only to the course-approved model: when the route port refuses (no team model), prepare
     * fails the request as not admitted, before any call, and the team sees the line once.
     */
    @Test
    void shouldFailTheTeamRequestWhenNoCourseApprovedModelRoutesIt() {
        admission = new RouteAdmission.Refused("NOT_TEAM_MODEL");

        TeamAttemptLease lease = leased();

        assertThat(prepare(lease))
                .isEqualTo(new PrepareResult.Refused(MentorAttempt.EndReason.NOT_ADMITTED, MentorRequest.State.FAILED));
        assertThat(row("mentor_request", request)).containsEntry("end_reason", "NOT_ADMITTED");
        assertThat(row("mentor_attempt", lease.attemptId())).containsEntry("route_payer", null);
        assertThat(feedback()).containsExactly("SILENT:NOT_ADMITTED");
        assertThat(lines()).hasSize(1);
    }

    /** A removed team may not have its review answered; the line still reaches its discussion. */
    @Test
    void shouldFailTheRequestOfARemovedTeam() {
        TeamAttemptLease lease = leased();
        owner.update("UPDATE project_team SET removed_at = now() WHERE id = ?", team.teamId());

        assertThat(prepare(lease))
                .isEqualTo(new PrepareResult.Refused(
                        MentorAttempt.EndReason.AUTHORIZATION_CHANGED, MentorRequest.State.FAILED));
        assertThat(feedback()).containsExactly("SILENT:AUTHORIZATION_CHANGED");
    }

    /** The read holds the team's current members, and a lost lease reads nothing. */
    @Test
    void shouldHoldTheMembersForAReadAndLoseItUnderAStaleLease() {
        TeamAttemptLease lease = leased();
        prepare(lease);

        assertThat(read(lease, List.of(review))).isEqualTo(new TeamReadHold.Held(List.of(seeds.account())));
        var stale = new TeamAttemptLease(
                team,
                lease.attemptId(),
                lease.requestId(),
                lease.requestVersion(),
                lease.workClass(),
                lease.leaseEpoch(),
                UUID.randomUUID(),
                lease.leasedUntil());
        assertThat(read(stale, List.of(review))).isEqualTo(new TeamReadHold.Lost());
    }

    /** The read reports the team's refusal as the request's end, and writes nothing. */
    @Test
    void shouldRefuseTheReadWhileTeamAiIsOff() {
        TeamAttemptLease lease = leased();
        prepare(lease);
        teamAiOff();

        assertThat(read(lease, List.of(review)))
                .isEqualTo(new TeamReadHold.Refused(MentorRequest.EndReason.TEAM_AI_NOT_PERMITTED));
        assertThat(row("mentor_request", request)).containsEntry("state", "RUNNING");
        assertThat(feedback()).isEmpty();
    }

    /** A member whose writes the fence refuses holds the team's work back: nothing is written, and a later claim runs. */
    @Test
    void shouldLoseThePrepareWhileAMembersWritesAreRefused() {
        TeamAttemptLease lease = leased();
        owner.update("UPDATE account SET status = 'BLOCKED' WHERE id = ?", seeds.account());

        assertThat(prepare(lease)).isEqualTo(new PrepareResult.Lost());
        assertThat(row("mentor_attempt", lease.attemptId())).containsEntry("state", "LEASED");
        assertThat(feedback()).isEmpty();
    }

    /** A team review request ends with a review decision; any other outcome is a defect that writes nothing. */
    @Test
    void shouldRollBackACommitOfATeamReviewWithAnAnswer() {
        TeamAttemptLease lease = leased();
        prepare(lease);

        assertThatThrownBy(() -> commit(lease, new Outcome.Answered(null, "Use a guard clause.")))
                .isInstanceOf(IllegalArgumentException.class);
        assertThat(row("mentor_request", request)).containsEntry("state", "RUNNING");
        assertThat(row("mentor_attempt", lease.attemptId())).containsEntry("state", "LEASED");
        assertThat(feedback()).isEmpty();
    }

    /** Seeds a sealed team review in this status with its event, its open request and one queued background attempt. */
    private void sealTeamReview(String status) {
        Long item = owner.queryForObject(
                """
                INSERT INTO item(workspace_id, kind, source_id, created_at) VALUES (?, 'test.item', ?, now())
                RETURNING id
                """, Long.class, seeds.workspace(), ThreadLocalRandom.current().nextLong(1, Long.MAX_VALUE));
        review = UUID.randomUUID();
        owner.update("""
                INSERT INTO review(id, workspace_id, item_id,item_kind, kind, item_version, origin, ordered_at, version_kind,
                    audience, audience_team_id, feedback_producer, status, completed_at)
                VALUES (?, ?, ?,(SELECT kind FROM item WHERE id=? AND workspace_id=?), 'ITEM', 'test:1', 'REQUEST', now(), 'ITEM_REVISION', 'TEAM', ?, 'TEAM', ?,
                    CASE WHEN ? = 'RUNNING' THEN NULL ELSE now() END)
                """, review, seeds.workspace(), item, item, seeds.workspace(), team.teamId(), status, status);
        UUID job = seeds.job(review, MentorReviewFixture.DIGEST);
        UUID event = UUID.randomUUID();
        owner.update("""
                INSERT INTO mentor_event(id, account_id, kind, disposition, workspace_id, review_id, job_id,
                    admission_digest, occurred_at, received_at, owner_kind, team_id)
                VALUES (?, NULL, 'REVIEW_SEALED', 'PENDING', ?, ?, ?, ?, now(), now(), 'TEAM', ?)
                """, event, seeds.workspace(), review, job, MentorReviewFixture.DIGEST, team.teamId());
        request = UUID.randomUUID();
        owner.update("""
                INSERT INTO mentor_request(id, account_id, kind, event_id, review_id, workspace_id, version, state,
                    opened_at, deadline, owner_kind, team_id)
                VALUES (?, NULL, 'REVIEW', ?, ?, ?, 1, 'OPEN', now(), now() + interval '2 hours', 'TEAM', ?)
                """, request, event, review, seeds.workspace(), team.teamId());
        owner.update("UPDATE mentor_event SET disposition = 'OPENED', request_id = ? WHERE id = ?", request, event);
        owner.update("""
                INSERT INTO mentor_attempt(id, account_id, request_id, request_version, work_class, state, claims,
                    lease_epoch, due_at, deadline, created_at, owner_kind, team_id, workspace_id)
                VALUES (?, NULL, ?, 1, 'BACKGROUND', 'QUEUED', 0, 0, now() - interval '1 minute',
                    now() + interval '1 hour', now(), 'TEAM', ?, ?)
                """, UUID.randomUUID(), request, team.teamId(), seeds.workspace());
    }

    private TeamAttemptLease leased() {
        var leases = claim(team, WorkClass.BACKGROUND, 1, LEASE);
        assertThat(leases).hasSize(1);
        return leases.getFirst();
    }

    /** Turns the team AI rule off: it follows the workspace's team mentor setting. */
    private void teamAiOff() {
        owner.update("UPDATE workspace SET team_mentor_enabled = false WHERE id = ?", seeds.workspace());
    }

    private PrepareResult prepare(TeamAttemptLease lease) {
        return Objects.requireNonNull(new TransactionTemplate(transactions).execute(status -> attempts.prepare(lease)));
    }

    private CommitResult commit(TeamAttemptLease lease, Outcome outcome) {
        return Objects.requireNonNull(
                new TransactionTemplate(transactions).execute(status -> attempts.commit(lease, outcome)));
    }

    private List<TeamAttemptLease> claim(ReviewScope.Team owning, WorkClass workClass, int limit, Duration lease) {
        return Objects.requireNonNull(new TransactionTemplate(transactions)
                .execute(status -> attempts.claim(owning, workClass, limit, lease)));
    }

    private TeamReadHold read(TeamAttemptLease lease, List<UUID> reviews) {
        return new TransactionTemplate(transactions).execute(status -> attempts.holdForRead(lease, reviews));
    }

    private Map<String, @Nullable Object> row(String table, UUID id) {
        return owner.queryForMap("SELECT * FROM " + table + " WHERE id = ?", id);
    }

    private List<@Nullable String> feedback() {
        return owner.queryForList(
                "SELECT state || ':' || coalesce(reason, 'null') FROM review_feedback WHERE review_id = ?",
                String.class,
                review);
    }

    private List<@Nullable String> lines() {
        return owner.queryForList(
                "SELECT m.kind FROM team_message m JOIN team_thread t ON t.id = m.thread_id WHERE t.review_id = ?",
                String.class,
                review);
    }
}

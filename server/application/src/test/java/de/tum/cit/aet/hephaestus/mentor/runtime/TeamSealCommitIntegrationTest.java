package de.tum.cit.aet.hephaestus.mentor.runtime;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import de.tum.cit.aet.hephaestus.accounts.auth.domain.AccountRepository;
import de.tum.cit.aet.hephaestus.accounts.auth.domain.IdentityRepository;
import de.tum.cit.aet.hephaestus.accounts.identity.IdentityProviderRepository;
import de.tum.cit.aet.hephaestus.accounts.privacy.spi.OwnerScope;
import de.tum.cit.aet.hephaestus.accounts.privacy.spi.PersonDataCopyFence;
import de.tum.cit.aet.hephaestus.accounts.privacy.spi.Removals;
import de.tum.cit.aet.hephaestus.mentor.context.ContextPacket;
import de.tum.cit.aet.hephaestus.mentor.conversation.spi.TeamMessageSourceKind;
import de.tum.cit.aet.hephaestus.mentor.conversation.spi.TeamPlacePosts;
import de.tum.cit.aet.hephaestus.mentor.conversation.spi.TeamPost;
import de.tum.cit.aet.hephaestus.mentor.metrics.MentorMetrics;
import de.tum.cit.aet.hephaestus.mentor.review.team.TeamChoices;
import de.tum.cit.aet.hephaestus.mentor.review.team.TeamSealLoop;
import de.tum.cit.aet.hephaestus.mentor.review.team.TeamSealPacket;
import de.tum.cit.aet.hephaestus.mentor.review.team.TeamSealPost;
import de.tum.cit.aet.hephaestus.mentor.review.team.TeamSealReply;
import de.tum.cit.aet.hephaestus.mentor.runtime.MentorAttempt.WorkClass;
import de.tum.cit.aet.hephaestus.mentor.spi.BasisKind;
import de.tum.cit.aet.hephaestus.mentor.spi.FrozenRoute;
import de.tum.cit.aet.hephaestus.mentor.spi.MentorDispatchFence;
import de.tum.cit.aet.hephaestus.mentor.spi.ModelCatalog;
import de.tum.cit.aet.hephaestus.mentor.spi.OnWorkFeedback;
import de.tum.cit.aet.hephaestus.mentor.spi.ReviewModelCalls;
import de.tum.cit.aet.hephaestus.mentor.spi.ReviewRouteAdmission;
import de.tum.cit.aet.hephaestus.mentor.spi.ReviewScope;
import de.tum.cit.aet.hephaestus.mentor.spi.RouteAdmission;
import de.tum.cit.aet.hephaestus.mentor.spi.SealedReviewRef;
import de.tum.cit.aet.hephaestus.mentor.spi.TeamDecisionReads;
import de.tum.cit.aet.hephaestus.mentor.spi.TeamGuidanceReads;
import de.tum.cit.aet.hephaestus.mentor.spi.TeamGuidanceReads.TeamGuidanceSince;
import de.tum.cit.aet.hephaestus.mentor.spi.TeamGuidanceWrites;
import de.tum.cit.aet.hephaestus.platform.logging.LogCapture;
import de.tum.cit.aet.hephaestus.reviews.model.Result;
import de.tum.cit.aet.hephaestus.reviews.review.ReviewIntegrationData;
import de.tum.cit.aet.hephaestus.reviews.spi.ResultOutcome;
import de.tum.cit.aet.hephaestus.reviews.spi.Results;
import de.tum.cit.aet.hephaestus.reviews.spi.ReviewKeyLock;
import de.tum.cit.aet.hephaestus.reviews.spi.SealedReviewReads;
import de.tum.cit.aet.hephaestus.reviews.spi.SealedTeamReviewHandoff;
import de.tum.cit.aet.hephaestus.reviews.spi.TeamAiReviewCheck;
import de.tum.cit.aet.hephaestus.testconfig.BaseIntegrationTest;
import de.tum.cit.aet.hephaestus.testconfig.PostgreSQLTestContainer;
import de.tum.cit.aet.hephaestus.workspaces.Membership.WorkspaceRole;
import de.tum.cit.aet.hephaestus.workspaces.MembershipService;
import de.tum.cit.aet.hephaestus.workspaces.project.spi.ProjectTeams;
import de.tum.cit.aet.hephaestus.workspaces.spi.WorkspaceLocks;
import io.micrometer.core.instrument.MeterRegistry;
import java.sql.Timestamp;
import java.time.Duration;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicInteger;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.support.JdbcTransactionManager;
import org.springframework.test.web.reactive.server.WebTestClient;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

/**
 * The commit of a team seal post over a sealed team review with one result (RV3 V24, V40, V45, § 4 the team commit).
 * A post that answered records the team feedback as delivered, the request's codes and the post, never the withheld
 * ending and its fixed line. An attempt whose basis changed ends withheld, with the fixed line and no post. The team
 * review is written with SQL as a copy of a personal one, as in {@code SealedReviewReadsIntegrationTest}.
 */
class TeamSealCommitIntegrationTest extends BaseIntegrationTest {
    private static final Duration LEASE = Duration.ofMinutes(2);
    private static final String EARLIER_GUIDANCE = "Check the route before the run.";

    @Autowired
    private MentorTeamAttemptRepository attemptRows;

    @Autowired
    private MentorTeamOwnerRepository teamOwners;

    @Autowired
    private MentorReviewSealedIntake intake;

    @Autowired
    private MentorReviewIntakePass intakePass;

    @Autowired
    private MentorCallSourceRepository callSourceRows;

    @Autowired
    private MentorReviewRepository reviewRows;

    @Autowired
    private TeamSealCommit sealCommit;

    @Autowired
    private MentorAttemptBasisRecorder basisRecorder;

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
    private PlatformTransactionManager transactions;

    @Autowired
    private SealedReviewReads reads;

    @Autowired
    private ReviewIntegrationData data;

    @Autowired
    private AccountRepository accounts;

    @Autowired
    private MembershipService memberships;

    @Autowired
    private IdentityRepository identities;

    @Autowired
    private IdentityProviderRepository providers;

    @Autowired
    private WebTestClient web;

    @Autowired
    private Results holds;

    @Autowired
    private TeamGuidanceWrites guidanceWrites;

    @Autowired
    private TeamGuidanceReads guidanceReads;

    /** The application's own connection, which joins the transaction of the commit. */
    @Autowired
    private JdbcTemplate app;

    /** Runs inside the commit, after its basis check and its guidance writes, right before the post. */
    private Runnable beforePost = () -> {};

    /** The table owner, which row-level security does not limit. */
    private final JdbcTemplate owner = PostgreSQLTestContainer.ownerJdbc();

    private final ObjectMapper mapper = new ObjectMapper();

    private ReviewIntegrationData.Scenario scenario;
    private long student;
    private long teamItem;
    private Result base;
    private long workspace;
    private ReviewScope.Team team;
    private UUID version;
    private long item;
    private UUID review;
    private UUID result;
    private MentorTeamAttempts attempts;

    @BeforeEach
    void setUp() {
        databaseTestUtils.cleanDatabase();
        scenario = data.scenario();
        workspace = Objects.requireNonNull(scenario.workspace().getId());
        // The commit holds each member's write fence, which admits only an account with a linked identity.
        student = MentorReviewFixture.linkedAccount(accounts, identities, providers);
        owner.update("UPDATE account SET status = 'ACTIVE' WHERE id = ?", student);
        memberships.createMembership(scenario.workspace(), student, WorkspaceRole.MEMBER);
        owner.update("UPDATE workspace SET team_mentor_enabled = true WHERE id = ?", workspace);
        UUID teamId = UUID.randomUUID();
        owner.update(
                "INSERT INTO project_team(id, workspace_id, name, created_at) VALUES (?, ?, 'Cups', now())",
                teamId,
                workspace);
        owner.update(
                "INSERT INTO project_team_member(id, workspace_id, team_id, account_id, joined_at)"
                        + " VALUES (gen_random_uuid(), ?, ?, ?, now())",
                workspace,
                teamId,
                student);
        team = new ReviewScope.Team(workspace, teamId);
        teamItem = Objects.requireNonNull(owner.queryForObject(
                "INSERT INTO team_item(workspace_id, team_id, kind, created_at) VALUES (?, ?, 'team.board', now())"
                        + " RETURNING id",
                Long.class,
                workspace,
                teamId));
        version = versionWithABoard();
        item = Objects.requireNonNull(owner.queryForObject(
                "INSERT INTO item(workspace_id, kind, source_id) VALUES (?, 'team.board', ?) RETURNING id",
                Long.class,
                workspace,
                teamItem));
        Instant sealedAt = Instant.now().minus(1, ChronoUnit.HOURS).truncatedTo(ChronoUnit.MICROS);
        base = data.result(scenario, ResultOutcome.DOES_NOT_APPLY, sealedAt, sealedAt, version.toString());
        review = teamReview(base, sealedAt, true);
        result = resultWithProblem(base, review);
        owner.update(
                "INSERT INTO team_result(result_id, team_id, workspace_id) VALUES (?, ?, ?)",
                result,
                teamId,
                workspace);
        admitSealedReview();
        FrozenRoute route = FrozenRoute.workspace(workspace, ModelCatalog.WORKSPACE, 11L, 12L);
        ReviewRouteAdmission routes = new ReviewRouteAdmission() {
            @Override
            public RouteAdmission admitReview(ReviewScope scope, SealedReviewRef sealed) {
                return new RouteAdmission.Admitted(route);
            }

            @Override
            public boolean routes(ReviewScope scope, SealedReviewRef sealed, FrozenRoute frozen) {
                return true;
            }
        };
        var rules = new ReviewKindRules(reviewRows, authority, routes, onWork, teamAi, sealCommit) {
            @Override
            public void committed(
                    MentorRequest request, MentorAttempt attempt, Outcome outcome, MentorRequest.State state) {
                beforePost.run();
                super.committed(request, attempt, outcome, state);
            }
        };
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
    }

    @Test
    void shouldCountAnEventThatOpenedARequestAndLogItWithIdsOnly() {
        UUID job = owner.queryForObject(
                "SELECT job_id FROM mentor_event WHERE workspace_id = ? AND review_id = ?",
                UUID.class,
                workspace,
                review);
        double before = taken("opened", "none");

        try (var logs = new LogCapture(MentorReviewSignals.class)) {
            assertThat(intakePass.admit(team, 10)).isOne();

            var events = logs.events("mentoring.review.event.taken");
            assertThat(events).hasSize(1);
            assertThat(events.getFirst())
                    .containsEntry("workspace.id", Long.toString(workspace))
                    .containsEntry("review.id", review.toString())
                    .containsEntry("job.id", Objects.requireNonNull(job).toString())
                    .containsEntry("mentor.event.disposition", "opened")
                    .containsEntry("mentor.event.reason", "none")
                    .hasSize(6);
        }

        assertThat(taken("opened", "none") - before).isEqualTo(1);
    }

    @Test
    void shouldCountAnEventThatTheIntakeRecordedByItsReason() {
        owner.update("UPDATE review_job SET admission_digest = 'different' WHERE workspace_id = ?", workspace);
        double before = taken("recorded", "event_mismatch");
        double opened = taken("opened", "none");

        assertThat(intakePass.admit(team, 10)).isOne();

        assertThat(taken("recorded", "event_mismatch") - before).isEqualTo(1);
        assertThat(taken("opened", "none")).as("no request opened").isEqualTo(opened);
    }

    @Autowired
    private MeterRegistry registry;

    private double taken(String disposition, String reason) {
        return registry.counter(MentorMetrics.REVIEW_EVENT, "disposition", disposition, "reason", reason)
                .count();
    }

    /**
     * A sealed team review reaches a claim through the seal's intake and the intake pass alone: one open request, one
     * queued background attempt and the team's ordering row, which the claim locks. A second pass writes nothing.
     */
    @Test
    void shouldOpenOneRequestAndAttemptThatAClaimTakesForASealedTeamReview() {
        assertThat(teamOwners()).isZero();
        assertThat(attempts.teams(null, 10)).containsExactly(team);

        takeUp();
        assertThat(intakePass.admit(team, 10)).isZero();

        assertThat(row("mentor_request", request()))
                .containsEntry("owner_kind", "TEAM")
                .containsEntry("team_id", team.teamId())
                .containsEntry("account_id", null)
                .containsEntry("review_id", review)
                .containsEntry("kind", "REVIEW")
                .containsEntry("state", "OPEN");
        assertThat(attemptsOfTheTeam()).containsExactly("QUEUED:BACKGROUND");
        assertThat(teamOwners()).isOne();
        assertThat(event()).containsExactly("OPENED:null");
        assertThat(claim())
                .singleElement()
                .extracting(TeamAttemptLease::requestId)
                .isEqualTo(request());
        assertThat(attemptsOfTheTeam()).containsExactly("LEASED:BACKGROUND");
    }

    /**
     * A team that is gone, an event whose job holds another admission, and one that reaches the pass too late get no
     * request: the event and the team's feedback record say why, and nothing says anything about the work.
     */
    @ParameterizedTest
    @CsvSource({
        "UPDATE mentor_event SET occurred_at = now() - make_interval(hours => 3) WHERE workspace_id = ?, EXPIRED",
        "UPDATE project_team SET removed_at = now() WHERE workspace_id = ?, TEAM_GONE",
        "UPDATE review_job SET admission_digest = 'another admission' WHERE workspace_id = ?, EVENT_MISMATCH"
    })
    void shouldRecordWhyAndOpenNothingForAReviewThatTheTeamMayNotHave(String change, String reason) {
        owner.update(change, workspace);

        assertThat(intakePass.admit(team, 10)).isEqualTo(1);

        assertThat(event()).containsExactly("RECORDED:" + reason);
        assertThat(owner.queryForObject(
                        "SELECT count(*) FROM mentor_request WHERE team_id = ?", Integer.class, team.teamId()))
                .isZero();
        assertThat(attemptsOfTheTeam()).isEmpty();
        assertThat(feedback()).containsExactly("SILENT:" + reason);
        assertThat(messages()).isEmpty();
        assertThat(attempts.teams(null, 10)).isEmpty();
    }

    /** The team's settings decide at the claim, so one that is off only while the pass runs loses no request. */
    @Test
    void shouldOpenTheTeamsRequestWhileTheTeamAiRuleRefusesAndLeaveTheRuleToTheClaim() {
        owner.update("UPDATE workspace SET team_mentor_enabled = false WHERE id = ?", workspace);

        takeUp();

        assertThat(event()).containsExactly("OPENED:null");
        assertThat(attemptsOfTheTeam()).containsExactly("QUEUED:BACKGROUND");
        assertThat(feedback()).isEmpty();
        assertThat(messages()).isEmpty();

        owner.update("UPDATE workspace SET team_mentor_enabled = true WHERE id = ?", workspace);

        assertThat(claim())
                .singleElement()
                .extracting(TeamAttemptLease::requestId)
                .isEqualTo(request());
    }

    @ParameterizedTest
    @CsvSource({"FAILED, EXECUTION_FAILED", "CANCELLED, CANCELLED_BY_ADMIN"})
    void shouldEndAnUnfinishedTeamReviewBeforeRoutingAModelCall(String status, String reason) {
        takeUp(status, reason);
        var lease = claim().getFirst();

        assertThat(prepare(lease))
                .isEqualTo(new PrepareResult.Refused(
                        MentorAttempt.EndReason.REVIEW_NOT_COMPLETED, MentorRequest.State.FAILED));
        assertThat(row("mentor_request", request()))
                .containsEntry("state", "FAILED")
                .containsEntry("end_reason", "REVIEW_NOT_COMPLETED");
        assertThat(attemptsOfTheTeam()).containsExactly("ENDED:BACKGROUND");
        assertThat(messages()).containsExactly("REVIEW_FEEDBACK:NOT_COMPOSED");
    }

    @Test
    void shouldWriteTheTeamPostForAPartialReview() {
        takeUp("PARTIAL", "EXECUTION_INCOMPLETE");
        assertThat(commit(prepareClaim(), sealPost()))
                .isEqualTo(new CommitResult.Settled(MentorAttempt.EndReason.ANSWERED, MentorRequest.State.ANSWERED));
        assertThat(messages()).containsExactly("REVIEW_FEEDBACK:COMPOSED");
        assertThat(feedback()).containsExactly("FEEDBACK:null");
    }

    /** A rule that is still off at the claim ends the opened request with its reason and the fixed line, once. */
    @Test
    void shouldEndTheOpenedRequestWithTheFixedLineWhenTheTeamAiRuleStillRefusesAtTheClaim() {
        owner.update("UPDATE workspace SET team_mentor_enabled = false WHERE id = ?", workspace);
        takeUp();

        assertThat(claim()).isEmpty();
        assertThat(claim()).isEmpty();

        assertThat(row("mentor_request", request()))
                .containsEntry("state", "FAILED")
                .containsEntry("end_reason", "TEAM_AI_NOT_PERMITTED")
                .containsEntry("post_outcome", "NOT_RUN");
        assertThat(attemptsOfTheTeam()).containsExactly("ENDED:BACKGROUND");
        assertThat(feedback()).containsExactly("SILENT:TEAM_AI_NOT_PERMITTED");
        assertThat(messages()).containsExactly("REVIEW_FEEDBACK:NOT_COMPOSED");
    }

    private int teamOwners() {
        return Objects.requireNonNull(owner.queryForObject(
                "SELECT count(*) FROM mentor_team_owner WHERE workspace_id = ? AND team_id = ?",
                Integer.class,
                workspace,
                team.teamId()));
    }

    private List<@Nullable String> attemptsOfTheTeam() {
        return owner.queryForList(
                "SELECT state || ':' || work_class FROM mentor_attempt WHERE owner_kind = 'TEAM' AND team_id = ?",
                String.class,
                team.teamId());
    }

    private List<@Nullable String> event() {
        return owner.queryForList(
                "SELECT disposition || ':' || coalesce(reason, 'null') FROM mentor_event WHERE team_id = ?",
                String.class,
                team.teamId());
    }

    /** V24, V45: the post answered, so the team feedback is delivered with its codes and no fixed line is written. */
    @Test
    void shouldDeliverTheSealPostWithItsCodesAndNoFixedLine() {
        TeamAttemptLease lease = prepared();

        assertThat(commit(lease, sealPost()))
                .isEqualTo(new CommitResult.Settled(MentorAttempt.EndReason.ANSWERED, MentorRequest.State.ANSWERED));

        assertThat(row("mentor_request", request()))
                .containsEntry("state", "ANSWERED")
                .containsEntry("end_reason", "REVIEWED")
                .containsEntry("post_outcome", "WRITTEN")
                .containsEntry("advice_outcome", "NOTHING_TO_SAY");
        assertThat(feedback()).containsExactly("FEEDBACK:null");
        assertThat(messages()).containsExactly("REVIEW_FEEDBACK:COMPOSED");
    }

    /**
     * RV3b2b: the commit writes the team's guidance from the same reply, under its locks and before the post, and the
     * request records what became of it as its advice.
     */
    @Test
    void shouldWriteTheTeamsGuidanceFromTheSealPostAndRecordItAsAdvice() {
        TeamAttemptLease lease = prepared();
        var plain = sealPost();
        var read = reads.forTeam(workspace, team.teamId(), review).getFirst();
        var change = new TeamGuidanceChange.Revise(
                read.result().candidate().practiceId(),
                null,
                "Plan a fallback for each route.",
                new TeamGuidanceWrites.Sources(
                        List.of(new TeamGuidanceWrites.ResultSource(result, null, read.versionId())), List.of()));

        assertThat(commit(lease, new Outcome.TeamReviewed(plain.decision(), plain.post(), List.of(change))))
                .isEqualTo(new CommitResult.Settled(MentorAttempt.EndReason.ANSWERED, MentorRequest.State.ANSWERED));

        assertThat(row("mentor_request", request()))
                .containsEntry("post_outcome", "WRITTEN")
                .containsEntry("advice_outcome", "WRITTEN");
        assertThat(owner.queryForList(
                        "SELECT text FROM team_advice_revision WHERE team_id = ?", String.class, team.teamId()))
                .containsExactly("Plan a fallback for each route.");
        assertThat(messages()).containsExactly("REVIEW_FEEDBACK:COMPOSED");
    }

    @Test
    void shouldRefuseGuidanceWhenItsResultWasMarkedAfterTheRead() {
        prepared();
        var plain = sealPost();
        var change = new TeamGuidanceChange.Revise(practice(), null, "Plan a fallback for each route.", sources());
        var reviewed = new Outcome.TeamReviewed(plain.decision(), plain.post(), List.of(change));
        owner.update(
                "INSERT INTO result_mark(id,workspace_id,result_id,reason) VALUES(gen_random_uuid(),?,?,'Wrong route')",
                workspace,
                result);

        var outcome = new TransactionTemplate(transactions).execute(status -> sealCommit.writeGuidance(reviewed));
        assertThat(outcome).isEqualTo(ReviewOutcome.GATE_REFUSED);
        assertThat(revisions()).isEmpty();
    }

    /**
     * The team's guidance came from an earlier seal, this call read it, and its reply revises it. The commit writes the
     * next revision before the post, and the post still rests on the revision that the call read: a replaced revision
     * keeps its text, so it still stands.
     */
    @Test
    void shouldPostOverTheGuidanceThatTheSameCommitRevises() {
        UUID seen = guidanceOfAnEarlierSeal();
        TeamAttemptLease lease = prepared();
        var plain = sealPost(guidanceReads.currentForTeam(workspace, team.teamId()));
        var change = new TeamGuidanceChange.Revise(practice(), seen, "Plan a fallback for each route.", sources());

        assertThat(commit(lease, new Outcome.TeamReviewed(plain.decision(), plain.post(), List.of(change))))
                .isEqualTo(new CommitResult.Settled(MentorAttempt.EndReason.ANSWERED, MentorRequest.State.ANSWERED));

        assertThat(row("mentor_request", request()))
                .containsEntry("post_outcome", "WRITTEN")
                .containsEntry("advice_outcome", "WRITTEN");
        assertThat(revisions()).containsExactly("1:" + EARLIER_GUIDANCE, "2:Plan a fallback for each route.");
        assertThat(messages()).containsExactly("REVIEW_FEEDBACK:COMPOSED");
        assertThat(adviceSources()).containsExactly(seen);
    }

    /** As above for a reply that retires the guidance: a retired revision keeps its text too. */
    @Test
    void shouldPostOverTheGuidanceThatTheSameCommitRetires() {
        UUID seen = guidanceOfAnEarlierSeal();
        TeamAttemptLease lease = prepared();
        var plain = sealPost(guidanceReads.currentForTeam(workspace, team.teamId()));
        var change = new TeamGuidanceChange.Retire(practice(), seen, TeamGuidanceWrites.RetireReason.RESOLVED);

        assertThat(commit(lease, new Outcome.TeamReviewed(plain.decision(), plain.post(), List.of(change))))
                .isEqualTo(new CommitResult.Settled(MentorAttempt.EndReason.ANSWERED, MentorRequest.State.ANSWERED));

        assertThat(row("mentor_request", request()))
                .containsEntry("post_outcome", "WRITTEN")
                .containsEntry("advice_outcome", "WRITTEN");
        assertThat(owner.queryForList("SELECT state FROM team_advice WHERE team_id = ?", String.class, team.teamId()))
                .containsExactly("RETIRED");
        assertThat(revisions()).containsExactly("1:" + EARLIER_GUIDANCE);
        assertThat(messages()).containsExactly("REVIEW_FEEDBACK:COMPOSED");
        assertThat(adviceSources()).containsExactly(seen);
    }

    /**
     * The team's guidance came from an earlier seal, and this call read it. The reply's guidance holds a retire with a
     * text, which a retire does not have, and a revise of a practice that the review did not assess. The check leaves
     * out each entry and accepts the reply, so the post goes out. The standing guidance stays as it was.
     */
    @Test
    void shouldPostAndKeepTheStandingGuidanceWhenNoGuidanceEntryOfTheReplyCanBeUsed() {
        UUID seen = guidanceOfAnEarlierSeal();
        TeamAttemptLease lease = prepared();
        var packet = packet(Set.of(), guidanceReads.currentForTeam(workspace, team.teamId()));
        long practice = practice();
        var checked = TeamSealReply.check(
                mapper,
                """
                {"body": "The route still has no fallback.", "citations": ["%s"], "choice": null, "revisits": [],
                 "guidance": [
                   {"practice": %d, "change": "RETIRE", "reason": "RESOLVED", "text": "The route has a fallback."},
                   {"practice": %d, "change": "REVISE", "text": "Plan a fallback for each route.",
                    "observations": ["%s"], "decisions": []}]}
                """.formatted(result, practice, practice + 1_000, result),
                packet,
                List.of(),
                new TeamSealReply.MemberNames(Set.of(), Set.of()));

        assertThat(checked).isInstanceOf(TeamSealReply.Accepted.class);
        var accepted = (TeamSealReply.Accepted) checked;
        assertThat(accepted.guidance())
                .containsExactly(
                        new TeamGuidanceChange.Invalid(
                                practice,
                                TeamGuidanceChange.Invalid.Reason.SHAPE,
                                new ReplyShape(ReplyShape.Path.GUIDANCE_ENTRY, ReplyShape.Rule.UNKNOWN_KEY)),
                        new TeamGuidanceChange.Invalid(
                                practice + 1_000, TeamGuidanceChange.Invalid.Reason.NOT_ASSESSED));
        var post = TeamSealPost.of(team, review, request(), packet, accepted);
        var reviewed = new Outcome.TeamReviewed(
                new ReviewDecision(ReviewOutcome.NOT_RUN, ReviewOutcome.WRITTEN), post, accepted.guidance());

        assertThat(commit(lease, reviewed))
                .isEqualTo(new CommitResult.Settled(MentorAttempt.EndReason.ANSWERED, MentorRequest.State.ANSWERED));

        assertThat(row("mentor_request", request()))
                .containsEntry("post_outcome", "WRITTEN")
                .containsEntry("advice_outcome", "TEXT_INVALID");
        assertThat(messages()).containsExactly("REVIEW_FEEDBACK:COMPOSED");
        assertThat(revisions()).containsExactly("1:" + EARLIER_GUIDANCE);
        assertThat(owner.queryForList("SELECT state FROM team_advice WHERE team_id = ?", String.class, team.teamId()))
                .containsExactly("CURRENT");
        assertThat(guidanceReads.currentForTeam(workspace, team.teamId()))
                .extracting(TeamGuidanceSince::revisionId)
                .containsExactly(seen);
    }

    /**
     * A row that the post rests on stops standing after the commit checked its basis: the team link of the cited result
     * goes inside the commit, after its guidance writes. The post checks every source before its message, so the whole
     * commit rolls back and says why. Committed again with a changed basis, the team gets the fixed line, once.
     */
    @Test
    void shouldEndWithAChangedBasisWhenASourceStopsStandingAfterTheBasisCheck() {
        TeamAttemptLease lease = prepared();
        var post = sealPost();
        beforePost =
                () -> app.update("DELETE FROM team_result WHERE result_id = ? AND workspace_id = ?", result, workspace);

        assertThatThrownBy(() -> commit(lease, post)).isInstanceOf(TeamPlacePosts.SourceNotStanding.class);
        beforePost = () -> {};

        assertThat(messages()).isEmpty();
        assertThat(owner.queryForObject("SELECT count(*) FROM team_result WHERE result_id = ?", Integer.class, result))
                .isOne();
        assertThat(commit(lease, new Outcome.Failed(Refusal.BASIS_CHANGED)))
                .isEqualTo(new CommitResult.Settled(MentorAttempt.EndReason.BASIS_CHANGED, MentorRequest.State.FAILED));
        assertThat(row("mentor_request", request()))
                .containsEntry("end_reason", "BASIS_CHANGED")
                .containsEntry("post_outcome", "NOT_RUN");
        assertThat(feedback()).containsExactly("SILENT:BASIS_CHANGED");
        assertThat(messages()).containsExactly("REVIEW_FEEDBACK:NOT_COMPOSED");
    }

    /** The team's guidance on the result's practice, as the seal of an earlier review writes it; its revision. */
    private UUID guidanceOfAnEarlierSeal() {
        long practice = practice();
        var sources = sources();
        var receipt = new TransactionTemplate(transactions).execute(status -> {
            var held = holds.holdForTeam(
                    workspace,
                    team.teamId(),
                    List.of(sources.results().getFirst().versionId()),
                    List.of(result),
                    List.of());
            return guidanceWrites.revise(
                    workspace,
                    team.teamId(),
                    practice,
                    EARLIER_GUIDANCE,
                    0,
                    new TeamGuidanceWrites.HeldSources(sources, held));
        });
        assertThat(receipt).isInstanceOf(TeamGuidanceWrites.Receipt.Written.class);
        return ((TeamGuidanceWrites.Receipt.Written) Objects.requireNonNull(receipt)).latestRevisionId();
    }

    private long practice() {
        return reads.forTeam(workspace, team.teamId(), review)
                .getFirst()
                .result()
                .candidate()
                .practiceId();
    }

    /** The review's result, with the version that it read. */
    private TeamGuidanceWrites.Sources sources() {
        var read = reads.forTeam(workspace, team.teamId(), review).getFirst();
        return new TeamGuidanceWrites.Sources(
                List.of(new TeamGuidanceWrites.ResultSource(result, null, read.versionId())), List.of());
    }

    private List<@Nullable String> revisions() {
        return owner.queryForList(
                "SELECT number || ':' || text FROM team_advice_revision WHERE team_id = ? ORDER BY number",
                String.class,
                team.teamId());
    }

    /** The guidance revisions that the review's message rests on. */
    private List<@Nullable UUID> adviceSources() {
        return owner.queryForList(
                "SELECT s.ref_id::uuid FROM team_message_source s JOIN team_message m ON m.id = s.message_id"
                        + " JOIN team_thread t ON t.id = m.thread_id WHERE t.review_id = ? AND s.kind = 'ADVICE'",
                UUID.class,
                review);
    }

    /**
     * A team's call leaves only while its lease holds the attempt on the call's model, the team may still have the
     * review answered, and its read is recorded.
     */
    @Test
    void shouldSendATeamsCallOnlyWhileItsLeaseRouteAndAuthorityHold() {
        TeamAttemptLease lease = prepared();
        var sent = new AtomicInteger();
        assertThat(send(lease, 11L, sent)).as("nothing read yet").isEqualTo(MentorDispatchFence.Admission.ENDED);
        recordRead(lease);

        assertThat(send(lease, 11L, sent)).isEqualTo(MentorDispatchFence.Admission.SENT);
        assertThat(send(lease, 99L, sent)).as("another model").isEqualTo(MentorDispatchFence.Admission.ENDED);
        assertThat(fence().send(
                                lease.attemptId(),
                                lease.leaseEpoch(),
                                FrozenRoute.workspace(workspace, ModelCatalog.INSTANCE, 11L, 12L),
                                ReviewModelCalls.Session.TEAM,
                                sent::incrementAndGet))
                .as("the other catalog's model with the same ids")
                .isEqualTo(MentorDispatchFence.Admission.ENDED);
        assertThat(fence().send(
                                lease.attemptId(),
                                lease.leaseEpoch() + 1,
                                FrozenRoute.workspace(workspace, ModelCatalog.WORKSPACE, 11L, 12L),
                                ReviewModelCalls.Session.TEAM,
                                sent::incrementAndGet))
                .as("another epoch")
                .isEqualTo(MentorDispatchFence.Admission.ENDED);
        owner.update("UPDATE workspace SET team_mentor_enabled = false WHERE id = ?", workspace);
        assertThat(send(lease, 11L, sent))
                .as("the team mentor turned off")
                .isEqualTo(MentorDispatchFence.Admission.ENDED);

        assertThat(sent).hasValue(1);
    }

    /**
     * The read's transaction ends before the call, which may then wait for capacity. A person's erasure that froze a
     * result in between, or a version that ended, keeps the packet from the provider.
     */
    @Test
    void shouldSendNothingOnceARowThatTheReadRecordedIsNoLongerRead() {
        TeamAttemptLease lease = prepared();
        recordRead(lease);
        var sent = new AtomicInteger();
        UUID erasure = UUID.randomUUID();
        owner.update(
                "INSERT INTO person_data_request(id, state, created_at, expires_at, version, selections_json,"
                        + " counts_json, completed_json) VALUES (?, 'ERASING', now(), now() + interval '1 day', 0, ?,"
                        + " '{}', '{}')",
                erasure,
                "{\"result\":{\"rows\":[{\"columns\":{\"id\":\"" + result + "\",\"workspace_id\":\"" + workspace
                        + "\"}}]}}");

        assertThat(send(lease, 11L, sent)).as("an erasure").isEqualTo(MentorDispatchFence.Admission.ENDED);

        owner.update("DELETE FROM person_data_request WHERE id = ?", erasure);
        assertThat(send(lease, 11L, sent)).isEqualTo(MentorDispatchFence.Admission.SENT);
        owner.update(
                "UPDATE team_item_version SET expires_at = now() - interval '1 second' WHERE id = ? AND workspace_id = ?",
                version,
                workspace);
        assertThat(send(lease, 11L, sent)).as("an ended version").isEqualTo(MentorDispatchFence.Admission.ENDED);

        assertThat(sent).hasValue(1);
    }

    /**
     * A later claim reads again and appends its edges. Its send rests on that read only, so a row that an earlier read
     * recorded and that has ended since does not end every later call.
     */
    @Test
    void shouldCheckOnlyTheLatestReadAtTheSend() {
        UUID earlierResult = earlierReview();
        TeamAttemptLease lease = prepared();
        recordRead(lease);
        var sent = new AtomicInteger();
        owner.update(
                "UPDATE team_item_version SET expires_at = now() - interval '1 second' WHERE workspace_id = ?"
                        + " AND sequence_number = 2",
                workspace);
        assertThat(send(lease, 11L, sent))
                .as("the earlier review ended")
                .isEqualTo(MentorDispatchFence.Admission.ENDED);

        assertThat(recordRead(lease).post().sources())
                .noneMatch(source -> source.id().equals(earlierResult));

        assertThat(send(lease, 11L, sent)).isEqualTo(MentorDispatchFence.Admission.SENT);
        assertThat(sent).hasValue(1);
    }

    private MentorReviewDispatch fence() {
        return new MentorReviewDispatch(callSourceRows, new TransactionTemplate(transactions), attempts);
    }

    private MentorDispatchFence.Admission send(TeamAttemptLease lease, long model, AtomicInteger sent) {
        return fence().send(
                        lease.attemptId(),
                        lease.leaseEpoch(),
                        FrozenRoute.workspace(workspace, ModelCatalog.WORKSPACE, model, 12L),
                        ReviewModelCalls.Session.TEAM,
                        sent::incrementAndGet);
    }

    /** Records what a read of the review finds as the attempt's basis, under the read's locks. */
    private Outcome.TeamReviewed recordRead(TeamAttemptLease lease) {
        var read = sealPost();
        var edges = read.post().sources().stream()
                .map(source -> new BasisEdge(
                        BasisKind.valueOf(source.kind().name()),
                        source.id().toString(),
                        source.revision(),
                        source.at()))
                .toList();
        new TransactionTemplate(transactions).executeWithoutResult(status -> {
            assertThat(attempts.holdForRead(lease, List.of(review))).isInstanceOf(TeamReadHold.Held.class);
            assertThat(attempts.recordBasis(lease, edges)).isTrue();
        });
        return read;
    }

    /** V40, V45: the version expired before the commit, so the attempt ends withheld and the team gets the line. */
    @Test
    void shouldWithholdWithTheFixedLineWhenTheBasisChangedBeforeTheCommit() {
        TeamAttemptLease lease = prepared();
        var post = sealPost();
        owner.update(
                "UPDATE team_item_version SET expires_at = now() - interval '1 second' WHERE id = ? AND workspace_id = ?",
                version,
                workspace);

        assertThat(commit(lease, post))
                .isEqualTo(new CommitResult.Settled(MentorAttempt.EndReason.BASIS_CHANGED, MentorRequest.State.FAILED));

        assertThat(row("mentor_request", request()))
                .containsEntry("end_reason", "BASIS_CHANGED")
                .containsEntry("post_outcome", "NOT_RUN");
        assertThat(feedback()).containsExactly("SILENT:BASIS_CHANGED");
        assertThat(messages()).containsExactly("REVIEW_FEEDBACK:NOT_COMPOSED");
    }

    /**
     * Opus 2: when the budget drops the earlier review's result, the earlier review goes with it and its version. The
     * store requires the version of every review that a post rests on, so the post commits.
     */
    @Test
    void shouldCommitAPostWhoseEarlierReviewTheBudgetDropped() {
        UUID earlierResult = earlierReview();
        TeamAttemptLease lease = prepared();

        var post = sealPost(Set.of(earlierResult));

        assertThat(post.post().sources())
                .noneMatch(source -> source.id().equals(earlierResult)
                        || (source.kind() == TeamMessageSourceKind.REVIEW
                                && !source.id().equals(review)));
        assertThat(commit(lease, post))
                .isEqualTo(new CommitResult.Settled(MentorAttempt.EndReason.ANSWERED, MentorRequest.State.ANSWERED));
        assertThat(messages()).containsExactly("REVIEW_FEEDBACK:COMPOSED");
    }

    /** 0a: a post that rests on the earlier review holds its version beside it, and commits. */
    @Test
    void shouldCommitAPostThatRestsOnTheEarlierReview() {
        UUID earlierResult = earlierReview();
        TeamAttemptLease lease = prepared();

        var post = sealPost(Set.of());

        assertThat(post.post().sources()).anyMatch(source -> source.id().equals(earlierResult));
        assertThat(commit(lease, post))
                .isEqualTo(new CommitResult.Settled(MentorAttempt.EndReason.ANSWERED, MentorRequest.State.ANSWERED));
        assertThat(messages()).containsExactly("REVIEW_FEEDBACK:COMPOSED");
    }

    /** An earlier team review of the same item, on its own version and sealed before the current one. */
    private UUID earlierReview() {
        UUID earlierVersion = UUID.randomUUID();
        owner.update(
                "INSERT INTO team_item_version(id, workspace_id, item_id, sequence_number, submitted_by, submitted_at,"
                        + " request_key, state, expires_at, title) VALUES (?, ?, ?, 2, ?, now(), gen_random_uuid(),"
                        + " 'AVAILABLE', now() + interval '30 days', 'Cup return, first try')",
                earlierVersion,
                workspace,
                teamItem,
                student);
        owner.update(
                "UPDATE result SET ended_at = recorded_at, end_reason = 'REPLACED' WHERE id = ? AND workspace_id = ?"
                        + " AND ended_at IS NULL",
                base.getId(),
                workspace);
        Instant sealedAt = Instant.now().minus(2, ChronoUnit.HOURS).truncatedTo(ChronoUnit.MICROS);
        Result earlierBase =
                data.result(scenario, ResultOutcome.DOES_NOT_APPLY, sealedAt, sealedAt, earlierVersion.toString());
        UUID earlier = teamReview(earlierBase, sealedAt, false);
        UUID earlierResult = resultWithProblem(earlierBase, earlier);
        owner.update(
                "INSERT INTO team_result(result_id, team_id, workspace_id) VALUES (?, ?, ?)",
                earlierResult,
                team.teamId(),
                workspace);
        assertThat(reads.previousForTeam(workspace, team.teamId(), review))
                .map(SealedReviewReads.PreviousTeamReview::reviewId)
                .hasValue(earlier);
        return earlierResult;
    }

    /**
     * From the sealed rows to the member's screen: every citation of the message, of its choice and of its revisit
     * opens its element of the reviewed version. An element that the version does not store, or that a citation names
     * in another version, is not listed. Once the version is withdrawn, the read answers as for an unknown review, so
     * no place reads as available.
     */
    @Test
    void shouldShowAMemberEachPlaceThatTheMessageCitesUntilItsVersionIsGone() {
        TeamAttemptLease lease = prepared();
        var row = reads.forTeam(workspace, team.teamId(), review).getFirst();
        var problem = row.result().problems().getFirst();
        var choice = new TeamSealLoop.ChoicePoint(
                new TeamChoices.Candidate(
                        problem.id(),
                        result,
                        row.result().candidate().practiceId(),
                        Objects.requireNonNull(row.problemIdentities().get(problem.id()))),
                List.of(new TeamPost.Option("retry", "Retry once"), new TeamPost.Option("skip", "Skip the step")),
                List.of(result));
        var decision = new TeamDecisionReads.Head(
                UUID.randomUUID(),
                UUID.randomUUID(),
                row.result().candidate().practiceId(),
                "key:labels",
                version,
                TeamDecisionReads.State.OPEN,
                null,
                Instant.now());
        var revisit = new TeamSealLoop.Revisit(
                decision, TeamPost.Conclusion.STILL_UNCERTAIN, "The entrance is still empty.", List.of(result));

        assertThat(commit(lease, sealPost(Set.of(), choice, List.of(revisit))))
                .isEqualTo(new CommitResult.Settled(MentorAttempt.EndReason.ANSWERED, MentorRequest.State.ANSWERED));

        var mentor = mentorMessage();
        assertThat(mentor.path("status").asString()).isEqualTo("COMPOSED");
        var route = "Route in version 1 of " + version;
        var entrance = "Entrance in version 1 of " + version;
        assertThat(places(mentor.path("citations"))).containsExactly(route, entrance);
        assertThat(places(mentor.path("choicePoint").path("citations"))).containsExactly(route, entrance);
        assertThat(places(mentor.path("revisits").path(0).path("citations"))).containsExactly(route, entrance);
        assertThat(mentor.path("answerUse").path("observations").asInt())
                .as("one observation, cited at two places")
                .isEqualTo(1);

        owner.update("UPDATE team_item_version SET state = 'WITHDRAWN', title = NULL WHERE id = ?", version);

        discussion().expectStatus().isNotFound();
    }

    /** The one message of the review's discussion, as a member of the team reads it. */
    private JsonNode mentorMessage() {
        var page = Objects.requireNonNull(discussion()
                .expectStatus()
                .isOk()
                .expectBody(JsonNode.class)
                .returnResult()
                .getResponseBody());
        assertThat(page.path("entries").path("content")).hasSize(1);
        return page.path("entries").path("content").path(0).path("mentor");
    }

    private WebTestClient.ResponseSpec discussion() {
        return web.get()
                .uri(
                        "/workspaces/{slug}/reviews/{id}/discussion",
                        scenario.workspace().getWorkspaceSlug(),
                        review)
                .headers(headers -> headers.setBearerAuth("mock-jwt-user-sub-" + student))
                .exchange();
    }

    /** Each citation as the member reads it: its label, and the version that it opens. */
    private List<String> places(JsonNode citations) {
        var places = new ArrayList<String>();
        for (var citation : citations) {
            assertThat(citation.path("observationId").asString()).isEqualTo(result.toString());
            assertThat(citation.path("available").asBoolean()).isTrue();
            var anchor = citation.path("anchor");
            places.add(anchor.path("label").asString() + " in version "
                    + anchor.path("versionSequence").asInt() + " of "
                    + anchor.path("versionId").asString());
        }
        return places;
    }

    /** The seal post as the handler commits it: the packet over the review's rows, citing its result. */
    private Outcome.TeamReviewed sealPost() {
        return sealPost(Set.of());
    }

    /** As above, as far as the call read it: the budget dropped the items of {@code dropped}. */
    private Outcome.TeamReviewed sealPost(Set<UUID> dropped) {
        return sealPost(dropped, null, List.of());
    }

    /** As above, with the team's guidance that the call read. */
    private Outcome.TeamReviewed sealPost(List<TeamGuidanceSince> guidance) {
        return sealPost(Set.of(), null, List.of(), guidance);
    }

    private Outcome.TeamReviewed sealPost(
            Set<UUID> dropped, TeamSealLoop.@Nullable ChoicePoint choice, List<TeamSealLoop.Revisit> revisits) {
        return sealPost(dropped, choice, revisits, List.of());
    }

    private Outcome.TeamReviewed sealPost(
            Set<UUID> dropped,
            TeamSealLoop.@Nullable ChoicePoint choice,
            List<TeamSealLoop.Revisit> revisits,
            List<TeamGuidanceSince> guidance) {
        var packet = packet(dropped, guidance);
        var reply = new TeamSealReply.Accepted(
                "The route still has no fallback.", List.of(result), choice, null, revisits, List.of(), List.of());
        var post = TeamSealPost.of(team, review, request(), packet, reply);
        return new Outcome.TeamReviewed(
                new ReviewDecision(ReviewOutcome.NOT_RUN, ReviewOutcome.WRITTEN), post, List.of());
    }

    /** The packet over the review's rows, as far as the call read it: the budget dropped the items of {@code dropped}. */
    private TeamSealPacket packet(Set<UUID> dropped, List<TeamGuidanceSince> guidance) {
        var rows = reads.forTeam(workspace, team.teamId(), review);
        assertThat(rows).extracting(row -> row.result().id()).containsExactly(result);
        Instant sealedAt = reads.sealedAt(workspace, team.teamId(), review).orElseThrow();
        var previous = reads.previousForTeam(workspace, team.teamId(), review).orElse(null);
        var built = TeamSealPacket.of(
                mapper,
                new TeamSealPacket.Input(
                        workspace,
                        team.teamId(),
                        review,
                        sealedAt,
                        rows,
                        previous,
                        List.of(),
                        Set.of(),
                        guidance,
                        new TeamSealReply.MemberNames(Set.of(), Set.of())));
        return built.read(new ContextPacket.Ready(
                "{}",
                built.items().stream()
                        .map(ContextPacket.Item::ref)
                        .filter(ref -> !dropped.contains(UUID.fromString(ref.id())))
                        .toList()));
    }

    /** The first version with its board of two cells: the database takes a snapshot only with its new version. */
    private UUID versionWithABoard() {
        UUID id = UUID.randomUUID();
        UUID board = UUID.randomUUID();
        var ownerTransactions =
                new TransactionTemplate(new JdbcTransactionManager(Objects.requireNonNull(owner.getDataSource())));
        ownerTransactions.executeWithoutResult(status -> {
            owner.update(
                    "INSERT INTO team_item_version(id, workspace_id, item_id, sequence_number, submitted_by,"
                            + " submitted_at, request_key, state, expires_at, title) VALUES (?, ?, ?, 1, ?, now(),"
                            + " gen_random_uuid(), 'AVAILABLE', now() + interval '30 days', 'Cup return')",
                    id,
                    workspace,
                    teamItem,
                    student);
            owner.update("""
                    INSERT INTO team_snapshot(id, workspace_id, version_id, snapshot_key, role, entry_route, content,
                        media_type, content_sha256, source_how, limitations)
                    VALUES (?, ?, ?, 'board', 'MAIN', 'PLUGIN_CAPTURE', 'board'::bytea, 'application/json',
                        encode(sha256('board'::bytea), 'hex'), 'MEMBER_SUPPLIED', '[]')
                    """, board, workspace, id);
            owner.update("""
                    INSERT INTO team_element(id, workspace_id, snapshot_id, element_id, kind, label, text,
                        first_line, last_line)
                    VALUES (gen_random_uuid(), ?, ?, 'route', 'cell', 'Route', 'Stairs only', 1, 1),
                           (gen_random_uuid(), ?, ?, 'entrance', 'cell', 'Entrance', 'Empty', 2, 2)
                    """, workspace, board, workspace, board);
        });
        return id;
    }

    /** One citation of an element, as the server admits it. */
    private static String citation(String versionId, String elementId) {
        return """
                {"sourceKind":"team.work.elements","sourcePath":"context/board.json","path":"context/board.json",
                 "startLine":1,"endLine":1,"quote":"Stairs only","anchor":{"versionId":"%s","snapshotKey":"board",
                 "elementId":"%s","kind":"cell","labelAtCapture":"As captured"}}
                """.formatted(versionId, elementId);
    }

    private TeamAttemptLease prepared() {
        takeUp();
        return prepareClaim();
    }

    private TeamAttemptLease prepareClaim() {
        var leases = claim();
        assertThat(leases).hasSize(1);
        var lease = leases.getFirst();
        assertThat(prepare(lease)).isInstanceOf(PrepareResult.Prepared.class);
        return lease;
    }

    private List<TeamAttemptLease> claim() {
        return Objects.requireNonNull(new TransactionTemplate(transactions)
                .execute(status -> attempts.claim(team, WorkClass.BACKGROUND, 1, LEASE)));
    }

    private PrepareResult prepare(TeamAttemptLease lease) {
        return Objects.requireNonNull(new TransactionTemplate(transactions).execute(status -> attempts.prepare(lease)));
    }

    private CommitResult commit(TeamAttemptLease lease, Outcome outcome) {
        return Objects.requireNonNull(
                new TransactionTemplate(transactions).execute(status -> attempts.commit(lease, outcome)));
    }

    /** A team review of the version, copied from the scenario's personal review and sealed for the team mentor. */
    private UUID teamReview(Result base, Instant sealedAt, boolean running) {
        UUID id = UUID.randomUUID();
        owner.update(
                """
                INSERT INTO review SELECT (jsonb_populate_record(NULL::review, to_jsonb(v) || jsonb_build_object(
                  'id', ?::text, 'event_id', NULL, 'request_key', NULL, 'request_digest', NULL, 'item_id', ?::bigint,
                  'audience', 'TEAM', 'audience_team_id', ?::text, 'version_kind', 'SUBMITTED_VERSION',
                  'feedback_producer', 'TEAM', 'sealed_at', ?::timestamptz,
                  'status', CASE WHEN ? THEN 'RUNNING' ELSE 'COMPLETE' END,
                  'completed_at', CASE WHEN ? THEN NULL ELSE v.completed_at END))).*
                FROM review v WHERE v.id = ? AND v.workspace_id = ?
                """,
                id.toString(),
                item,
                team.teamId().toString(),
                Timestamp.from(sealedAt),
                running,
                running,
                base.getReviewId(),
                workspace);
        owner.update("""
                INSERT INTO review_practice SELECT (jsonb_populate_record(NULL::review_practice, to_jsonb(p)
                  || jsonb_build_object('review_id', ?::text))).*
                FROM review_practice p WHERE p.review_id = ? AND p.workspace_id = ?
                """, id.toString(), base.getReviewId(), workspace);
        owner.update("""
                INSERT INTO review_item SELECT (jsonb_populate_record(NULL::review_item, to_jsonb(m)
                  || jsonb_build_object('review_id', ?::text, 'item_id', ?::bigint, 'state', 'LISTED',
                    'result_id', NULL, 'job_id', NULL, 'staged_payload', NULL, 'staged_attempt', NULL))).*
                FROM review_item m WHERE m.review_id = ? AND m.workspace_id = ?
                """, id.toString(), item, base.getReviewId(), workspace);
        // The personal original ends, so the team's copy is the only current result of its practice and item.
        owner.update(
                "UPDATE result SET ended_at = recorded_at, end_reason = 'REPLACED' WHERE id = ? AND workspace_id = ?",
                base.getId(),
                workspace);
        return id;
    }

    /**
     * The team review's result: a copy of the base result on the team item, {@code NOT_MET} with one problem, in one
     * statement because the database checks the problem count at the end of the statement. The result cites the route
     * of its version. The problem cites the route again, the entrance, an element that no snapshot holds and the route
     * of another version.
     */
    private UUID resultWithProblem(Result base, UUID reviewId) {
        UUID id = UUID.randomUUID();
        String read = Objects.requireNonNull(base.getItemVersion());
        String ofResult = "[" + citation(read, "route") + "]";
        String ofProblem = "["
                + String.join(
                        ",",
                        citation(read, "route"),
                        citation(read, "entrance"),
                        citation(read, "never-stored"),
                        citation(UUID.randomUUID().toString(), "route"))
                + "]";
        owner.update("""
                WITH copied AS (INSERT INTO result SELECT (jsonb_populate_record(NULL::result, to_jsonb(r)
                  || jsonb_build_object('id', ?::text, 'review_id', ?::text, 'item_id', ?::bigint,
                    'person_account_id', NULL, 'outcome', 'NOT_MET', 'ended_at', r.recorded_at,
                    'end_reason', 'REPLACED', 'evidence', (r.evidence - 'inapplicability')
                      || jsonb_build_object('citations', ?::jsonb)))).*
                  FROM result r WHERE r.id = ? AND r.workspace_id = ? RETURNING id, workspace_id)
                INSERT INTO problem(id, workspace_id, result_id, position, severity, summary, explanation, citations,
                  basis, identity)
                SELECT gen_random_uuid(), workspace_id, id, 0, 'MINOR', 'The route has no fallback',
                  'The route has no fallback', ?::jsonb,
                  '{"type":"duty","criterionQuote":"Plan a fallback","event":0,"explanation":"The route has no fallback"}'::jsonb,
                  'key:route-fallback' FROM copied
                """, id.toString(), reviewId.toString(), item, ofResult, base.getId(), workspace, ofProblem);
        return id;
    }

    /** The seal's intake of the team review, under the seal's copy fence and member locks. */
    private void admitSealedReview() {
        UUID job = new MentorReviewFixture(owner, student, workspace).job(review, MentorReviewFixture.DIGEST);
        new TransactionTemplate(transactions).executeWithoutResult(status -> {
            copies.holdForCapture();
            assertThat(intake.lockMembers(workspace, team.teamId())).containsExactly(student);
            assertThat(intake.admitTeam(new SealedTeamReviewHandoff.SealedTeamReview(
                            workspace, review, job, team.teamId(), MentorReviewFixture.DIGEST, Instant.now())))
                    .isInstanceOf(SealedTeamReviewHandoff.TeamAdmission.Admitted.class);
        });
    }

    /** The intake pass takes up the team's event and opens its request. */
    private void takeUp() {
        takeUp("COMPLETE", null);
    }

    private void takeUp(String status, @Nullable String reason) {
        owner.update(
                "UPDATE review SET status = ?, stop_reason = ?, completed_at = now() WHERE workspace_id = ? AND id = ?",
                status,
                reason,
                workspace,
                review);
        assertThat(intakePass.admit(team, 10)).isEqualTo(1);
    }

    private UUID request() {
        return Objects.requireNonNull(
                owner.queryForObject("SELECT id FROM mentor_request WHERE team_id = ?", UUID.class, team.teamId()));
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

    private List<@Nullable String> messages() {
        return owner.queryForList(
                "SELECT m.kind || ':' || coalesce(m.status, 'null') FROM team_message m"
                        + " JOIN team_thread t ON t.id = m.thread_id WHERE t.review_id = ?",
                String.class,
                review);
    }
}

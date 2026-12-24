package de.tum.cit.aet.hephaestus.reviews.review.setup;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.catchThrowable;

import de.tum.cit.aet.hephaestus.accounts.auth.domain.Account;
import de.tum.cit.aet.hephaestus.accounts.auth.domain.AccountRepository;
import de.tum.cit.aet.hephaestus.accounts.auth.domain.AiChoice;
import de.tum.cit.aet.hephaestus.accounts.auth.spi.AccountDirectory;
import de.tum.cit.aet.hephaestus.agentruns.run.model.ModelRoute;
import de.tum.cit.aet.hephaestus.aimodels.catalog.LlmConnectionRepository;
import de.tum.cit.aet.hephaestus.aimodels.catalog.LlmModelPrice;
import de.tum.cit.aet.hephaestus.aimodels.catalog.LlmModelPriceRepository;
import de.tum.cit.aet.hephaestus.aimodels.catalog.LlmModelRepository;
import de.tum.cit.aet.hephaestus.aimodels.catalog.LlmModelResolver;
import de.tum.cit.aet.hephaestus.aimodels.catalog.PricingMode;
import de.tum.cit.aet.hephaestus.aimodels.config.MemberAiRoutingAdapter;
import de.tum.cit.aet.hephaestus.aimodels.config.ModelPurpose;
import de.tum.cit.aet.hephaestus.aimodels.config.RunModelPortFixtures;
import de.tum.cit.aet.hephaestus.aimodels.config.WorkspaceModelAssignmentRepository;
import de.tum.cit.aet.hephaestus.practices.DefinitionTestFixtures;
import de.tum.cit.aet.hephaestus.practices.PracticeRepository;
import de.tum.cit.aet.hephaestus.practices.PracticeVersionService;
import de.tum.cit.aet.hephaestus.practices.model.PracticeState;
import de.tum.cit.aet.hephaestus.practices.spi.ReviewedByKind;
import de.tum.cit.aet.hephaestus.reviews.job.ReviewJobRepository;
import de.tum.cit.aet.hephaestus.reviews.job.ReviewMemberAiPolicy;
import de.tum.cit.aet.hephaestus.reviews.review.ReviewIntegrationData;
import de.tum.cit.aet.hephaestus.reviews.review.ReviewIntegrationData.Scenario;
import de.tum.cit.aet.hephaestus.reviews.review.ReviewPracticeRepository;
import de.tum.cit.aet.hephaestus.reviews.spi.ReviewAssignmentQuery;
import de.tum.cit.aet.hephaestus.reviews.spi.ReviewModelBindings;
import de.tum.cit.aet.hephaestus.reviews.spi.ReviewQueue;
import de.tum.cit.aet.hephaestus.reviews.spi.ReviewService;
import de.tum.cit.aet.hephaestus.reviews.spi.TeamReviewRequests;
import de.tum.cit.aet.hephaestus.testconfig.AccountFixtures;
import de.tum.cit.aet.hephaestus.testconfig.AdmittedReviewJobFixtures;
import de.tum.cit.aet.hephaestus.testconfig.BaseIntegrationTest;
import de.tum.cit.aet.hephaestus.work.spi.ItemKind;
import de.tum.cit.aet.hephaestus.work.spi.TeamSubmissions;
import de.tum.cit.aet.hephaestus.work.spi.TeamSubmissions.CaptureRoute;
import de.tum.cit.aet.hephaestus.work.spi.TeamSubmissions.Draft;
import de.tum.cit.aet.hephaestus.work.spi.TeamSubmissions.Sender;
import de.tum.cit.aet.hephaestus.work.spi.TeamSubmissions.Submitted;
import de.tum.cit.aet.hephaestus.workspaces.Membership.WorkspaceRole;
import de.tum.cit.aet.hephaestus.workspaces.MembershipService;
import de.tum.cit.aet.hephaestus.workspaces.spi.DataHandlingTier;
import de.tum.cit.aet.hephaestus.workspaces.spi.TeamAiPermission;
import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.TimeUnit;
import java.util.stream.Stream;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.core.ParameterizedTypeReference;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.web.reactive.server.WebTestClient;
import org.springframework.transaction.support.TransactionTemplate;
import org.springframework.web.ErrorResponseException;
import tools.jackson.databind.ObjectMapper;

/**
 * A current member of a team asks for the review of a version that the team submitted, under the setup that staff
 * offered the team (ADR 0165, ADR 0167 decision 1). Each version gets one review for each setup and set of practice
 * versions. Every row of the case table in LF-BUILD-1-DESIGN.md § "W4 design" has a test here.
 */
class TeamReviewRequestIntegrationTest extends BaseIntegrationTest {

    private static final ItemKind BOARD = new ItemKind("team.board");
    private static final String OFFER = "/workspaces/{slug}/admin/team-projects/{team}/review-setup";
    private static final String REQUEST = "/workspaces/{slug}/team-projects/{team}/reviews";

    @Autowired
    private ReviewIntegrationData data;

    @Autowired
    private LlmConnectionRepository connections;

    @Autowired
    private LlmModelRepository models;

    @Autowired
    private LlmModelPriceRepository prices;

    @Autowired
    private WorkspaceModelAssignmentRepository bindings;

    @Autowired
    private LlmModelResolver resolver;

    @Autowired
    private ObjectMapper mapper;

    @Autowired
    private WebTestClient client;

    @Autowired
    private JdbcTemplate jdbc;

    @Autowired
    private TransactionTemplate transactions;

    @Autowired
    private TeamSubmissions submissions;

    @Autowired
    private AccountRepository accounts;

    @Autowired
    private AccountDirectory directory;

    @Autowired
    private MembershipService memberships;

    @Autowired
    private PracticeVersionService practiceVersions;

    @Autowired
    private PracticeRepository practices;

    @Autowired
    private ReviewPracticeRepository reviewPractices;

    @Autowired
    private ReviewModelBindings reviewModels;

    @Autowired
    private ReviewService reviews;

    @Autowired
    private ReviewQueue queue;

    @Autowired
    private ReviewAssignmentQuery assignments;

    @Autowired
    private ReviewJobRepository jobs;

    @Autowired
    private ReviewMemberAiPolicy aiPolicy;

    @Autowired
    private MemberAiRoutingAdapter routing;

    @Autowired
    private TeamReviewRequests teamReviewRequests;

    private int documents;
    private Scenario course;
    private String admin;
    private UUID team;
    private UUID setup;
    private long alice;
    private long bob;
    private long practiceId;

    @BeforeEach
    void setUp() {
        course = data.scenario();
        // A review plans only with a model bound to practice reviews; no run calls it.
        AdmittedReviewJobFixtures.snapshot(course.workspace(), connections, models, bindings, resolver, mapper);
        jdbc.update("UPDATE workspace SET team_mentor_enabled = true WHERE id = ?", workspace());
        admin = ReviewIntegrationData.memberToken(course);
        team = UUID.randomUUID();
        jdbc.update(
                "INSERT INTO project_team(id, workspace_id, name, created_at) VALUES (?, ?, 'Cups', now())",
                team,
                workspace());
        alice = member();
        bob = member();
        practiceId = practice();
        setup = offered(team, List.of(practiceId));
    }

    @Test
    void shouldStartTheTeamsReviewWhenAMemberRequestsAnAvailableVersion() {
        var version = submit(alice);

        UUID review = requested(alice, version);

        assertThat(jdbc.queryForMap(
                        "SELECT kind, version_kind, audience, audience_team_id, item_version, setup_id, origin,"
                                + " requested_by_id FROM review WHERE id = ?",
                        review))
                .containsEntry("kind", "ITEM")
                .containsEntry("version_kind", "SUBMITTED_VERSION")
                .containsEntry("audience", "TEAM")
                .containsEntry("audience_team_id", team)
                .containsEntry("item_version", version.versionId().toString())
                .containsEntry("setup_id", setup)
                .containsEntry("origin", "REQUEST")
                .containsEntry("requested_by_id", alice);
    }

    @Test
    void shouldReviewOneSubmittedVersionAgainstAllFiveOfferedPractices() {
        var ids = List.of(practiceId, practice(), practice(), practice(), practice());
        setup = offered(team, ids);
        var version = submit(alice);

        UUID review = requested(alice, version);

        assertThat(requested(bob, version)).isEqualTo(review);
        assertThat(reviewPractices.findByWorkspaceIdAndReviewIdOrderByPracticeIdAsc(workspace(), review))
                .extracting(row -> row.getPracticeId())
                .containsExactlyElementsOf(ids);
    }

    @Test
    void shouldReviewOnlyTheLivePracticeAndKeepTheSetupWhenAnAdminStoppedTheOther() {
        long stopped = practice();
        setup = offered(team, List.of(practiceId, stopped));
        setReviewer(stopped, ReviewedByKind.NOBODY);
        var version = submit(alice);

        UUID review = requested(alice, version);

        assertThat(practicesOf(review)).containsExactly(practiceId);
        assertThat(jdbc.queryForObject("SELECT setup_id FROM review WHERE id = ?", UUID.class, review))
                .isEqualTo(setup);
        assertThat(setupPractices(setup)).containsExactly(practiceId, stopped);
        // The key counts the practices that ran, so a member can still ask again after a failed review.
        end(review, "FAILED");
        UUID retry = requested(bob, version);
        assertThat(retry).isNotEqualTo(review);
        assertThat(practicesOf(retry)).containsExactly(practiceId);
    }

    @Test
    void shouldRefuseWithTheStoppedPracticesAndHowToStartOneWhenHephaestusReviewsNoneOfTheSetup() {
        long other = practice();
        setup = offered(team, List.of(practiceId, other));
        setReviewer(practiceId, ReviewedByKind.NOBODY);
        setReviewer(other, ReviewedByKind.NOBODY);
        var version = submit(alice);

        var problem = json(request(alice, version).expectStatus().isEqualTo(422));

        var slugs = Stream.of(slug(practiceId), slug(other)).sorted().toList();
        assertThat(problem)
                .containsEntry(
                        "detail",
                        "Hephaestus reviews none of the practices in this review setup now. People or nobody review "
                                + slugs.get(0) + ", " + slugs.get(1) + ". To start one again, a workspace owner or"
                                + " admin opens it in Practice setup and sets Reviewed by to Hephaestus. For a"
                                + " practice edited in the practice repository, change or restore its folder there"
                                + " and sync the repository, or choose Edit in Hephaestus on the practice first.");
        assertThat(problem)
                .extractingByKey("label")
                .extracting("code")
                .isEqualTo("review.refused.setup-practices-stopped");
        assertThat(reviewsOf(version)).isEmpty();
        assertThat(setupPractices(setup)).containsExactly(practiceId, other);
    }

    @Test
    void shouldReviewAStoppedPracticeAgainOnceAnAdminStartsItWithNoChangeToTheSetup() {
        long stopped = practice();
        setup = offered(team, List.of(practiceId, stopped));
        setReviewer(stopped, ReviewedByKind.NOBODY);
        var version = submit(alice);
        UUID withoutIt = requested(alice, version);

        setReviewer(stopped, ReviewedByKind.HEPHAESTUS);
        UUID withIt = requested(bob, version);

        assertThat(withIt).isNotEqualTo(withoutIt);
        assertThat(practicesOf(withoutIt)).containsExactly(practiceId);
        assertThat(practicesOf(withIt)).containsExactly(practiceId, stopped);
        assertThat(jdbc.queryForObject("SELECT setup_id FROM review WHERE id = ?", UUID.class, withIt))
                .isEqualTo(setup);
    }

    /** A stop keeps the version, so the setup skips the practice by its state and a resume restores it. */
    @Test
    void shouldSkipAStoppedPracticeAndReviewItAgainAfterTheResume() {
        long stopped = practice();
        setup = offered(team, List.of(practiceId, stopped));
        setState(stopped, "STOPPED");
        var version = submit(alice);

        UUID withoutIt = requested(alice, version);
        assertThat(practicesOf(withoutIt)).containsExactly(practiceId);

        setState(practiceId, "STOPPED");
        var other = submit(alice);
        var problem = json(request(alice, other).expectStatus().isEqualTo(422));
        var slugs = Stream.of(slug(practiceId), slug(stopped)).sorted().toList();
        assertThat(problem)
                .containsEntry(
                        "detail",
                        "Hephaestus reviews none of the practices in this review setup now. Stopped: " + slugs.get(0)
                                + ", " + slugs.get(1)
                                + ". A workspace owner or admin can resume one in Practice setup.");
        assertThat(reviewsOf(other)).isEmpty();

        setState(practiceId, "ACTIVE");
        setState(stopped, "ACTIVE");
        assertThat(practicesOf(withoutIt)).containsExactly(practiceId);
        assertThat(reviewsOf(version)).containsExactly(withoutIt);
        assertThat(practicesOf(requested(bob, version))).containsExactly(practiceId, stopped);
    }

    @Test
    void shouldReturnTheSameReviewWhenTheSameOrAnotherMemberRequestsTheVersionAgain() {
        var version = submit(alice);

        UUID first = requested(alice, version);

        assertThat(requested(alice, version)).isEqualTo(first);
        assertThat(requested(bob, version)).isEqualTo(first);
        assertThat(reviewsOf(version)).containsExactly(first);
    }

    @Test
    void shouldMakeOneReviewWhenTwoMembersRequestTheVersionAtOnce() throws Exception {
        var version = submit(alice);

        var byAlice = CompletableFuture.supplyAsync(() -> requested(alice, version));
        var byBob = CompletableFuture.supplyAsync(() -> requested(bob, version));

        UUID review = byAlice.get(30, TimeUnit.SECONDS);
        assertThat(byBob.get(30, TimeUnit.SECONDS)).isEqualTo(review);
        assertThat(reviewsOf(version)).containsExactly(review);
    }

    @Test
    void shouldReturnTheReviewWhileItIsQueuedOrOnceItIsComplete() {
        var version = submit(alice);
        UUID review = requested(alice, version);

        assertThat(requested(bob, version)).isEqualTo(review);
        end(review, "COMPLETE");

        assertThat(requested(bob, version)).isEqualTo(review);
        assertThat(reviewsOf(version)).containsExactly(review);
    }

    @Test
    void shouldStartANewReviewAfterAFailedOrPartialOneAndReturnItWhileItRuns() {
        var version = submit(alice);
        UUID failed = requested(alice, version);
        end(failed, "FAILED");

        UUID retry = requested(bob, version);

        assertThat(retry).isNotEqualTo(failed);
        assertThat(requested(alice, version)).isEqualTo(retry);
        assertThat(requested(bob, version)).isEqualTo(retry);
        end(retry, "PARTIAL");
        UUID second = requested(alice, version);
        assertThat(second).isNotIn(failed, retry);
        assertThat(requested(bob, version)).isEqualTo(second);
        assertThat(reviewsOf(version)).hasSize(3);
    }

    @Test
    void shouldKeepTheKeyOfARunningReviewWhenAnOlderReviewOfTheVersionEndsLate() {
        var version = submit(alice);
        UUID older = requested(alice, version);
        changePractice();
        UUID current = requested(bob, version);
        assertThat(current).isNotEqualTo(older);

        // The review made with the old practice version fails late: it must not move the key of the running one.
        end(older, "FAILED");

        assertThat(requested(alice, version)).isEqualTo(current);
        assertThat(requested(bob, version)).isEqualTo(current);
        assertThat(reviewsOf(version)).containsExactly(older, current);
    }

    @Test
    void shouldReturnACancelledReviewAndStartNothingNew() {
        var version = submit(alice);
        UUID review = requested(alice, version);
        end(review, "CANCELLED");

        assertThat(requested(bob, version)).isEqualTo(review);
        assertThat(reviewsOf(version)).containsExactly(review);
    }

    @Test
    void shouldRefuseAWithdrawnOrExpiredVersionAndStartNothing() {
        var withdrawn = submit(alice);
        var expired = submit(alice);
        jdbc.update(
                "UPDATE team_item_version SET state = 'WITHDRAWN', title = NULL WHERE id = ?", withdrawn.versionId());
        jdbc.update("UPDATE team_item_version SET state = 'EXPIRED', title = NULL WHERE id = ?", expired.versionId());

        request(alice, withdrawn).expectStatus().isEqualTo(422).expectBody(Void.class);
        request(alice, expired).expectStatus().isEqualTo(422).expectBody(Void.class);

        assertThat(reviewsOf(withdrawn)).isEmpty();
        assertThat(reviewsOf(expired)).isEmpty();
    }

    @Test
    void shouldAnswerEverythingTheCallerMayNotSeeWithTheSameNotFound() {
        var version = submit(alice);
        // A workspace member in no team. An account outside the workspace never reaches the route (below).
        long outsider = member(true);
        long staff = staff();
        long former = member();
        jdbc.update("DELETE FROM project_team_member WHERE account_id = ?", former);
        UUID otherTeam = team("Mugs");
        long stranger = member(otherTeam);
        var elsewhere = submit(stranger, otherTeam);

        var bodies = List.of(
                body(request(outsider, version)),
                body(request(staff, version)),
                body(request(former, version)),
                body(request(stranger, version)),
                body(request(alice, elsewhere)),
                body(request(alice, team, UUID.randomUUID(), setup)),
                body(request(alice, team, version.versionId(), UUID.randomUUID())),
                body(request(alice, UUID.randomUUID(), version.versionId(), setup)));

        assertThat(bodies).allSatisfy(body -> assertThat(body).isEqualTo(bodies.getFirst()));
        assertThat(reviewsOf(version)).isEmpty();
        assertThat(reviewsOf(elsewhere)).isEmpty();
    }

    /** The web app sends no setup, because no member reads its id. */
    @Test
    void shouldReviewUnderTheCurrentSetupOnceWhenNoSetupIsNamed() throws Exception {
        var version = submit(alice);
        setup = offered(team, List.of(practice()));

        var click = CompletableFuture.supplyAsync(() -> requestedWithoutSetup(alice, version));
        var secondClick = CompletableFuture.supplyAsync(() -> requestedWithoutSetup(alice, version));

        UUID review = click.get(30, TimeUnit.SECONDS);
        assertThat(secondClick.get(30, TimeUnit.SECONDS)).isEqualTo(review);
        assertThat(requested(bob, version)).isEqualTo(review);
        assertThat(reviewsOf(version)).containsExactly(review);
        assertThat(jdbc.queryForObject("SELECT setup_id FROM review WHERE id = ?", UUID.class, review))
                .isEqualTo(setup);
    }

    @Test
    void shouldRefuseEveryoneOutsideTheTeamAlikeWhenNoSetupIsNamed() {
        var version = submit(alice);
        long former = member();
        jdbc.update("DELETE FROM project_team_member WHERE account_id = ?", former);
        long stranger = member(team("Mugs"));

        var unknown = body(request(alice, team, UUID.randomUUID(), null));

        assertThat(List.of(
                        body(request(former, team, version.versionId(), null)),
                        body(request(stranger, team, version.versionId(), null)),
                        body(request(staff(), team, version.versionId(), null))))
                .containsOnly(unknown);
        assertThat(reviewsOf(version)).isEmpty();
    }

    @Test
    void shouldTellAMemberThatTheTeamHasNoSetupWhenNoSetupIsNamed() {
        var version = submit(alice);
        withdraw(team);

        assertThat(body(request(alice, team, version.versionId(), null)))
                .isEqualTo("404 Not Found Your team has no review setup now. Ask a workspace admin to offer one.");
        assertThat(reviewsOf(version)).isEmpty();
    }

    @Test
    void shouldAnswerNotFoundToAnAccountOutsideTheWorkspaceBeforeTheRouteIsReached() {
        var version = submit(alice);

        request(member(false), version).expectStatus().isNotFound().expectBody(Void.class);

        assertThat(reviewsOf(version)).isEmpty();
    }

    @Test
    void shouldAnswerNotFoundWhenTheTeamWasRemovedOrHasNoSetup() {
        var version = submit(alice);
        UUID bare = team("Mugs");
        long member = member(bare);
        var theirs = submit(member, bare);

        request(member, bare, theirs.versionId(), setup)
                .expectStatus()
                .isNotFound()
                .expectBody(Void.class);
        withdraw(bare);
        request(member, bare, theirs.versionId(), setup)
                .expectStatus()
                .isNotFound()
                .expectBody(Void.class);
        jdbc.update("UPDATE project_team SET removed_at = now() WHERE id = ?", team);

        request(alice, version).expectStatus().isNotFound().expectBody(Void.class);
        assertThat(reviewsOf(version)).isEmpty();
    }

    @Test
    void shouldAnswerNotFoundForAStaleSetupAfterANewOffer() {
        var version = submit(alice);
        offered(team, List.of(practice()));

        request(alice, team, version.versionId(), setup)
                .expectStatus()
                .isNotFound()
                .expectBody(Void.class);

        assertThat(reviewsOf(version)).isEmpty();
    }

    @Test
    void shouldAnswerNotFoundForAnAccountThatIsNotActive() {
        var version = submit(alice);
        jdbc.update("UPDATE account SET status = 'BLOCKED' WHERE id = ?", alice);

        assertThat(directory.find(alice)).isPresent();
        var refusal =
                catchThrowable(() -> teamReviewRequests.request(workspace(), team, alice, version.versionId(), null));

        assertThat(refusal)
                .isInstanceOfSatisfying(
                        ErrorResponseException.class,
                        refused -> assertThat(refused.getStatusCode().value()).isEqualTo(404));
        assertThat(reviewsOf(version)).isEmpty();
    }

    @Test
    void shouldStartAReviewOfEachVersionAndKeepEarlierReviewsRunning() {
        var first = submit(alice);
        var second = submit(alice, first);

        UUID reviewOfFirst = requested(alice, first);
        UUID reviewOfSecond = requested(alice, second);

        assertThat(reviewOfSecond).isNotEqualTo(reviewOfFirst);
        assertThat(status(reviewOfFirst)).isIn("QUEUED", "RUNNING");
        // Version 1 can still be asked for while version 2 is the newest.
        assertThat(requested(bob, first)).isEqualTo(reviewOfFirst);
    }

    @Test
    void shouldStartTheReviewWhateverTheMemberChoseAndWhileAnotherReviewOfTheItemRuns() {
        directory.setAiChoice(alice, AiChoice.NO_AI, "2026-12-23");
        var first = submit(alice);
        var second = submit(alice, first);

        UUID one = requested(alice, first);
        UUID two = requested(alice, second);

        // The second request is of the same item while the first review still runs, which a person's review refuses.
        assertThat(status(one)).isIn("QUEUED", "RUNNING");
        assertThat(List.of(one, two)).doesNotHaveDuplicates();
    }

    @Test
    void shouldAnswerTooManyRequestsToAMemberPastTheQuotaWhileAnotherMemberStillGetsTheRunningReview() {
        var first = submit(alice);
        UUID running = requested(alice, first);
        var more = new ArrayList<Submitted>();
        for (int i = 0; i < 4; i++) more.add(submit(alice, first));
        for (var version : more) requested(alice, version);

        var sixth = submit(alice, first);

        request(alice, sixth).expectStatus().isEqualTo(429).expectBody(Void.class);
        assertThat(reviewsOf(sixth)).isEmpty();
        assertThat(requested(bob, first)).isEqualTo(running);
    }

    @Test
    void shouldRefuseAMemberWhenTheTeamAiRuleIsOffAndWriteNoReviewJobOrRequestRow() {
        var version = submit(alice);
        long requestsBefore = requestRows(alice);
        jdbc.update("UPDATE workspace SET team_mentor_enabled = false WHERE id = ?", workspace());

        var detail = json(request(alice, version).expectStatus().isEqualTo(422));

        assertThat(detail).containsEntry("detail", TeamAiPermission.NOT_PERMITTED);
        assertThat(reviewsOf(version)).isEmpty();
        assertThat(jdbc.queryForObject(
                        "SELECT count(*) FROM review_job j JOIN review r ON r.id = j.review_id"
                                + " WHERE r.workspace_id = ? AND r.item_version = ?",
                        Long.class,
                        workspace(),
                        version.versionId().toString()))
                .isZero();
        assertThat(requestRows(alice)).isEqualTo(requestsBefore);
    }

    @Test
    void shouldRefuseWhenTheWorkspaceTurnedRequestedReviewsOff() {
        var version = submit(alice);
        jdbc.update("UPDATE workspace SET practice_review_request_enabled = false WHERE id = ?", workspace());

        request(alice, version).expectStatus().isEqualTo(422).expectBody(Void.class);

        assertThat(reviewsOf(version)).isEmpty();
    }

    @Test
    void shouldBindTheTeamReviewToTheModelWithoutAPersonWhateverTheMembersChose() {
        directory.setAiChoice(alice, AiChoice.IN_HOUSE_ONLY, "2026-12-23");
        directory.setAiChoice(bob, AiChoice.NO_AI, "2026-12-23");
        var version = submit(alice);

        UUID review = requested(alice, version);

        // The review's frozen method is what its job later runs with: the model for no person, not a member's.
        var frozen = Objects.requireNonNull(reviewPractices
                .findByWorkspaceIdAndReviewIdOrderByPracticeIdAsc(workspace(), review)
                .getFirst()
                .getMethod());
        List<@Nullable Long> nobody = Collections.singletonList(null);
        assertThat(frozen.models()).isEqualTo(reviewModels.models(workspace(), nobody));
        assertThat(frozen.models().getFirst().model()).isNotNull();
    }

    @Test
    void shouldQueueTheTeamsReviewForItsModelWhenAMemberRequestsASubmittedVersion() {
        directory.setAiChoice(alice, AiChoice.IN_HOUSE_ONLY, "2026-12-23");
        directory.setAiChoice(bob, AiChoice.NO_AI, "2026-12-23");
        var version = submit(alice);
        priceTheReviewModel();

        UUID review = requested(alice, version);

        // What the agent runtime's listener does before the request commits: queue the review's job. The review of a
        // team board must queue, not fail for want of an owner that says whose work the board is.
        transactions.executeWithoutResult(status -> {
            var snapshot = reviews.find(workspace(), review).orElseThrow();
            long item = snapshot.item().itemId();
            queue.enqueue(snapshot, item, assignments.executable(workspace(), review, item));
        });

        var job = jobs.findByReviewIdAndWorkspaceIdOrderByAvailableAtAsc(review, workspace())
                .getFirst();
        Optional<ModelRoute> bound = transactions.execute(status -> aiPolicy.route(job));
        assertThat(Objects.requireNonNull(bound))
                .isPresent()
                .get()
                .isEqualTo(transactions.execute(status -> RunModelPortFixtures.route(
                        workspace(),
                        routing.binding(workspace(), ModelPurpose.PRACTICE_REVIEW, null)
                                .orElseThrow(),
                        resolver)));
    }

    /** A queued review is admitted at the price of its instance model, so the bound model needs an open price row. */
    private void priceTheReviewModel() {
        transactions.executeWithoutResult(status -> {
            var model = Objects.requireNonNull(bindings.findByWorkspaceIdAndPurposeAndDataHandlingTier(
                            workspace(), ModelPurpose.PRACTICE_REVIEW, DataHandlingTier.UNDECLARED)
                    .orElseThrow()
                    .getInstanceModel());
            if (prices.findByModelIdAndEffectiveToIsNull(Objects.requireNonNull(model.getId()))
                    .isPresent()) return;
            var price = new LlmModelPrice();
            price.setModel(model);
            price.setPricingMode(PricingMode.PRICED);
            price.setPer1mInputUsd(BigDecimal.ONE);
            price.setPer1mOutputUsd(BigDecimal.ONE);
            price.setPer1mCacheReadUsd(BigDecimal.ONE);
            price.setPer1mCacheWriteUsd(BigDecimal.ONE);
            price.setEffectiveFrom(Instant.now());
            prices.save(price);
        });
    }

    private UUID requested(long account, Submitted version) {
        return UUID.fromString(String.valueOf(
                json(request(account, version).expectStatus().isOk()).get("reviewId")));
    }

    private UUID requestedWithoutSetup(long account, Submitted version) {
        return UUID.fromString(String.valueOf(json(request(account, team, version.versionId(), null)
                        .expectStatus()
                        .isOk())
                .get("reviewId")));
    }

    private WebTestClient.ResponseSpec request(long account, Submitted version) {
        return request(account, team, version.versionId(), setup);
    }

    private WebTestClient.ResponseSpec request(long account, UUID teamId, UUID versionId, @Nullable UUID setupId) {
        return client.post()
                .uri(REQUEST, course.workspace().getWorkspaceSlug(), teamId)
                .headers(headers -> headers.setBearerAuth("mock-jwt-user-sub-" + account))
                .bodyValue(
                        setupId == null
                                ? Map.of("versionId", versionId)
                                : Map.of("setupId", setupId, "versionId", versionId))
                .exchange();
    }

    private static Map<String, Object> json(WebTestClient.ResponseSpec response) {
        return Objects.requireNonNull(response.expectBody(new ParameterizedTypeReference<Map<String, Object>>() {})
                .returnResult()
                .getResponseBody());
    }

    /** What a refusal says, without the path: the answers to compare. */
    private static String body(WebTestClient.ResponseSpec response) {
        var problem = json(response);
        return problem.get("status") + " " + problem.get("title") + " " + problem.get("detail");
    }

    private UUID offered(UUID target, List<Long> practiceIds) {
        var created = client.post()
                .uri(OFFER, course.workspace().getWorkspaceSlug(), target)
                .headers(headers -> headers.setBearerAuth(admin))
                .bodyValue(Map.of("practiceIds", practiceIds, "requestKey", UUID.randomUUID()))
                .exchange()
                .expectStatus()
                .isCreated();
        return UUID.fromString(String.valueOf(json(created).get("id")));
    }

    private void withdraw(UUID target) {
        client.delete()
                .uri(OFFER, course.workspace().getWorkspaceSlug(), target)
                .headers(headers -> headers.setBearerAuth(admin))
                .exchange()
                .expectStatus()
                .isNoContent()
                .expectBody(Void.class);
    }

    /** A new current version of the offered practice: the setup now reviews with other practice versions. */
    private void changePractice() {
        transactions.executeWithoutResult(status -> practiceVersions.append(
                practices.findById(practiceId).orElseThrow(),
                DefinitionTestFixtures.withCriteria(DefinitionTestFixtures.teamBoard(), "Return every cup"),
                course.account().getId()));
    }

    /** What an admin does in Practice setup: {@code NOBODY} stops the practice, {@code HEPHAESTUS} starts it again. */
    private void setReviewer(long practice, ReviewedByKind by) {
        transactions.executeWithoutResult(status -> practiceVersions.append(
                practices.findById(practice).orElseThrow(),
                DefinitionTestFixtures.reviewedBy(DefinitionTestFixtures.teamBoard(), by),
                course.account().getId()));
    }

    private void setState(long practice, String state) {
        client.patch()
                .uri(
                        "/workspaces/{slug}/practices/{practice}/state",
                        course.workspace().getWorkspaceSlug(),
                        slug(practice))
                .headers(headers -> headers.setBearerAuth(admin))
                .contentType(MediaType.APPLICATION_JSON)
                .bodyValue(Map.of("state", state))
                .exchange()
                .expectStatus()
                .isOk()
                .expectBody(Void.class);
    }

    private String slug(long practice) {
        return practices.findById(practice).orElseThrow().getSlug();
    }

    private List<Long> practicesOf(UUID review) {
        return reviewPractices.findByWorkspaceIdAndReviewIdOrderByPracticeIdAsc(workspace(), review).stream()
                .map(row -> row.getPracticeId())
                .toList();
    }

    private List<@Nullable Long> setupPractices(UUID setupId) {
        return jdbc.queryForList(
                "SELECT practice_id FROM review_setup_practice WHERE workspace_id = ? AND setup_id = ?"
                        + " ORDER BY practice_id",
                Long.class,
                workspace(),
                setupId);
    }

    private long practice() {
        return Objects.requireNonNull(transactions.execute(status -> practiceVersions
                .create(new PracticeVersionService.NewPractice(
                        workspace(),
                        "team-" + UUID.randomUUID().toString().substring(0, 8),
                        BOARD,
                        DefinitionTestFixtures.teamBoard(),
                        null,
                        0,
                        course.account().getId(),
                        PracticeState.ACTIVE,
                        null,
                        null))
                .getId()));
    }

    private Submitted submit(long account) {
        return submit(account, team, null);
    }

    private Submitted submit(long account, Submitted sameItem) {
        return submit(account, team, sameItem.itemId());
    }

    private Submitted submit(long account, UUID teamId) {
        return submit(account, teamId, null);
    }

    private Submitted submit(long account, UUID teamId, @Nullable Long itemId) {
        // Each version differs, because a submission equal to the head returns the head.
        String text = """
                {"normalizer":"figma-selection/1","elements":[\
                {"id":"1:1","kind":"sticky","parent":null,"text":"Return the cup at counter %d"}],"limitations":[]}""".formatted(documents++);
        byte[] document = text.getBytes(StandardCharsets.UTF_8);
        return submissions.submit(
                new Sender(workspace(), teamId, account),
                CaptureRoute.PLUGIN_CAPTURE,
                new Draft(itemId, BOARD, "figma-selection/1", document, "Cup return", null, null, null),
                UUID.randomUUID());
    }

    private List<@Nullable UUID> reviewsOf(Submitted version) {
        return jdbc.queryForList(
                "SELECT id FROM review WHERE workspace_id = ? AND item_version = ? ORDER BY ordered_at, id",
                UUID.class,
                workspace(),
                version.versionId().toString());
    }

    private String status(UUID review) {
        return Objects.requireNonNull(
                jdbc.queryForObject("SELECT status FROM review WHERE id = ?", String.class, review));
    }

    private void end(UUID review, String status) {
        @Nullable
        String reason = switch (status) {
            case "FAILED" -> "EXECUTION_FAILED";
            case "PARTIAL" -> "TIMED_OUT";
            case "CANCELLED" -> "CANCELLED_BY_ADMIN";
            default -> null;
        };
        jdbc.update(
                "UPDATE review SET status = ?, stop_reason = ?, completed_at = now() WHERE id = ?",
                status,
                reason,
                review);
    }

    private long requestRows(long account) {
        return Objects.requireNonNull(jdbc.queryForObject(
                "SELECT count(*) FROM review WHERE workspace_id = ? AND requested_by_id = ? AND origin = 'REQUEST'",
                Long.class,
                workspace(),
                account));
    }

    private long member() {
        return member(team);
    }

    private long member(UUID teamId) {
        long id = member(true);
        jdbc.update(
                "INSERT INTO project_team_member(id, workspace_id, team_id, account_id, joined_at)"
                        + " VALUES (gen_random_uuid(), ?, ?, ?, now())",
                workspace(),
                teamId,
                id);
        return id;
    }

    /** A workspace member who is in no team yet, or one who is not in the workspace's course at all. */
    private long member(boolean inWorkspace) {
        long id = Objects.requireNonNull(accounts.save(AccountFixtures.withStatus("Student", Account.Status.ACTIVE))
                .getId());
        if (inWorkspace) memberships.createMembership(course.workspace(), id, WorkspaceRole.MEMBER);
        return id;
    }

    private long staff() {
        long id = Objects.requireNonNull(accounts.save(AccountFixtures.withStatus("Staff", Account.Status.ACTIVE))
                .getId());
        memberships.createMembership(course.workspace(), id, WorkspaceRole.ADMIN);
        return id;
    }

    private UUID team(String name) {
        UUID id = UUID.randomUUID();
        jdbc.update(
                "INSERT INTO project_team(id, workspace_id, name, created_at) VALUES (?, ?, ?, now())",
                id,
                workspace(),
                name);
        offered(id, List.of(practice()));
        return id;
    }

    private long workspace() {
        return Objects.requireNonNull(course.workspace().getId());
    }
}

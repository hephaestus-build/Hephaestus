package de.tum.cit.aet.hephaestus.reviews.review;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import de.tum.cit.aet.hephaestus.accounts.auth.domain.Account;
import de.tum.cit.aet.hephaestus.accounts.auth.domain.AccountRepository;
import de.tum.cit.aet.hephaestus.mentor.feedback.FeedbackQueryRepository;
import de.tum.cit.aet.hephaestus.practices.contract.PracticeLevel;
import de.tum.cit.aet.hephaestus.practices.contract.ReviewDigests;
import de.tum.cit.aet.hephaestus.practices.spi.ReviewPracticeQueries;
import de.tum.cit.aet.hephaestus.practices.spi.ReviewPracticeQueries.PracticeFacts;
import de.tum.cit.aet.hephaestus.practices.version.DefinitionTestFixtures;
import de.tum.cit.aet.hephaestus.practices.version.PracticeQuestion;
import de.tum.cit.aet.hephaestus.practices.version.PracticeVersionService;
import de.tum.cit.aet.hephaestus.reviews.adapter.ResultAccountAbsorptionContributor;
import de.tum.cit.aet.hephaestus.reviews.model.Result;
import de.tum.cit.aet.hephaestus.reviews.result.ResultClaimWriter;
import de.tum.cit.aet.hephaestus.reviews.result.ResultQueryFilter;
import de.tum.cit.aet.hephaestus.reviews.result.ResultRepository;
import de.tum.cit.aet.hephaestus.reviews.review.ReviewIntegrationData.Scenario;
import de.tum.cit.aet.hephaestus.reviews.review.model.ReviewItem;
import de.tum.cit.aet.hephaestus.reviews.review.model.ReviewPractice;
import de.tum.cit.aet.hephaestus.reviews.spi.CapturedTextProbe;
import de.tum.cit.aet.hephaestus.reviews.spi.Currentness;
import de.tum.cit.aet.hephaestus.reviews.spi.ResultEndReason;
import de.tum.cit.aet.hephaestus.reviews.spi.ResultMarkKind;
import de.tum.cit.aet.hephaestus.reviews.spi.ResultOutcome;
import de.tum.cit.aet.hephaestus.reviews.spi.ResultSort;
import de.tum.cit.aet.hephaestus.reviews.spi.ReviewItemState;
import de.tum.cit.aet.hephaestus.reviews.spi.ReviewKind;
import de.tum.cit.aet.hephaestus.reviews.spi.ReviewOrigin;
import de.tum.cit.aet.hephaestus.reviews.spi.ReviewPracticeStatus;
import de.tum.cit.aet.hephaestus.reviews.spi.ReviewRequest;
import de.tum.cit.aet.hephaestus.reviews.spi.ReviewStatus;
import de.tum.cit.aet.hephaestus.testconfig.BaseIntegrationTest;
import de.tum.cit.aet.hephaestus.testconfig.ItemFixtures;
import de.tum.cit.aet.hephaestus.work.spi.ItemEventName;
import de.tum.cit.aet.hephaestus.work.spi.ItemRef;
import de.tum.cit.aet.hephaestus.work.spi.ItemVersion;
import de.tum.cit.aet.hephaestus.work.spi.ReviewRequestReason;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.data.domain.PageRequest;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.transaction.annotation.Transactional;
import tools.jackson.databind.json.JsonMapper;

/**
 * A setup review and a review without a setup each keep their own current result of a practice, item and person, and
 * every reader that assumed one open result per pair reads one lineage. One test per row of the lineage case table.
 */
@Transactional
class LineageCurrentResultsIntegrationTest extends BaseIntegrationTest {
    @Autowired
    ReviewIntegrationData data;

    @Autowired
    ReviewAdmissionData admissions;

    @Autowired
    ResultClaimWriter writer;

    @Autowired
    ResultRepository results;

    @Autowired
    ResultAccountAbsorptionContributor absorption;

    @Autowired
    AccountRepository accounts;

    @Autowired
    ReviewReadinessEdge readiness;

    @Autowired
    ReviewItemRepository reviewItems;

    @Autowired
    ReviewPracticeRepository assignments;

    @Autowired
    PracticeVersionService versions;

    @Autowired
    ReviewDigests reviewDigests;

    @Autowired
    ReviewPracticeQueries practiceQueries;

    @Autowired
    FeedbackQueryRepository feedbackQueries;

    @Autowired
    JdbcClient jdbc;

    @Autowired
    JsonMapper json;

    Scenario s;
    long ws;
    long developer;
    UUID setup;
    Instant now;

    @BeforeEach
    void setUp() {
        s = data.scenario();
        ws = Objects.requireNonNull(s.workspace().getId());
        developer = Objects.requireNonNull(s.account().getId());
        setup = data.setup(s);
        now = Instant.now();
    }

    @Test
    void shouldKeepEachLineagesCurrentResultAndSupersedeOnlyInsideALineage() {
        var scan = claim(now.minusSeconds(50), null);
        var setupReview = claim(now.minusSeconds(40), setup);
        assertThat(endReason(scan))
                .as("row 3b: the setup review leaves the scan current")
                .isEqualTo("OPEN");
        assertThat(endReason(setupReview)).isEqualTo("OPEN");

        var newer = claim(now.minusSeconds(30), setup);
        var late = claim(now.minusSeconds(60), setup);
        assertThat(endReason(setupReview)).isEqualTo(ResultEndReason.REPLACED.name());
        assertThat(endReason(late)).isEqualTo(ResultEndReason.OUTRANKED.name());
        assertThat(endReason(scan))
                .as("a newer setup review neither replaces nor outranks the scan")
                .isEqualTo("OPEN");
        assertThat(results.findCurrentClaim(ws, practice(), item(), developer, null))
                .map(Result::getId)
                .contains(scan.getId());
        assertThat(results.findCurrentClaim(ws, practice(), item(), developer, setup))
                .map(Result::getId)
                .contains(newer.getId());
    }

    @Test
    void shouldReuseOnlyAResultOfTheRequestingReviewsLineage() {
        var withoutSetup = data.result(s, ResultOutcome.MET, now.minusSeconds(20));
        var ofSetup = data.resultInSetup(s, ResultOutcome.MET, now.minusSeconds(10), version(), setup, true);
        var scan = data.activeReview(s, developer, ReviewStatus.QUEUED, now, null);
        var setupReview = data.activeReview(s, developer, ReviewStatus.QUEUED, now, null, setup);

        assertThat(reuse(scan.getId(), scan.getItemVersion()))
                .as("a review without a setup does not reuse the setup review's result")
                .map(Result::getId)
                .contains(withoutSetup.getId());
        assertThat(reuse(setupReview.getId(), setupReview.getItemVersion()))
                .as("a setup review does not reuse the result of a review without a setup")
                .map(Result::getId)
                .contains(ofSetup.getId());
    }

    @Test
    void shouldReuseThePinnedResultAfterADeliveryEditButNotAfterANewQuestion() {
        var earlier = data.result(s, ResultOutcome.MET, now.minusSeconds(20));
        var practice = s.practice();
        var original = practice.getCurrentVersion();
        var deliveryEdit = DefinitionTestFixtures.withLineNotes(versions.definitionOf(original), false);
        versions.append(practice, deliveryEdit, developer);
        var reader = data.activeReview(s, developer, ReviewStatus.QUEUED, now, null);
        assertThat(reuse(reader.getId(), reader.getItemVersion()))
                .map(Result::getPracticeVersionId)
                .contains(earlier.getPracticeVersionId());
        assertThat(earlier.getPracticeVersionId()).isEqualTo(original.getId());

        versions.append(
                practice,
                DefinitionTestFixtures.withQuestions(
                        deliveryEdit, List.of(new PracticeQuestion("purpose", "Does the description explain why?"))),
                developer);
        var changed = data.activeReview(s, developer, ReviewStatus.QUEUED, now.plusSeconds(1), null);
        assertThat(reuse(changed.getId(), changed.getItemVersion())).isEmpty();
    }

    @Test
    void shouldCompareAcrossEngineBuildsButReuseOnlyWithinOneBuild() {
        var earlier = data.result(s, ResultOutcome.NOT_MET, now.minusSeconds(30));
        var reader = data.activeReview(s, developer, ReviewStatus.QUEUED, now, null);
        assertThat(reuse(reader.getId(), reader.getItemVersion())).isPresent();
        jdbc.sql("""
                UPDATE review_practice SET method = jsonb_set(method, '{engineBuild}', to_jsonb(repeat('0',64)))
                WHERE workspace_id=:ws AND review_id=:review
                """).param("ws", ws).param("review", earlier.getReviewId()).update();
        assertThat(reuse(reader.getId(), reader.getItemVersion())).isEmpty();
        results.endCurrent(ws, item(), ResultEndReason.WORK_CHANGED, now.minusSeconds(25));
        var later = data.result(s, ResultOutcome.NOT_MET, now.minusSeconds(10));
        assertThat(results.findPreviousComparable(
                        ws, later.getId(), List.of(Objects.requireNonNull(later.getPracticeVersionId()))))
                .map(Result::getId)
                .contains(earlier.getId());
    }

    @Test
    void shouldSkipOnlyThePracticeWhoseReviewDigestAndWorkAreCurrent() {
        var earlier = data.result(s, ResultOutcome.MET, now.minusSeconds(20));
        var pinned = ItemFixtures.snapshot(
                        new ItemRef(ws, item(), s.item().getKind(), s.item().getSourceId(), null, null), Map.of())
                .version(new ItemVersion(version(), null))
                .build();
        var occasion = Set.of(new ItemEventName("scm.pull_request.closed"));
        var current = Map.of(earlier.getId(), Currentness.CURRENT);
        var definition = versions.definitionOf(s.practice().getCurrentVersion());
        versions.append(s.practice(), DefinitionTestFixtures.withLineNotes(definition, false), developer);

        assertThatThrownBy(() -> readiness.pending(pinned, occasion, selected(), current))
                .isInstanceOfSatisfying(
                        ReviewRequestRejected.class,
                        rejection ->
                                assertThat(rejection.eventReason()).isEqualTo(ReviewRequestReason.ALREADY_CURRENT));
        assertThat(readiness.pending(pinned, occasion, selected(), Map.of()))
                .extracting(PracticeFacts::id)
                .containsExactly(practice());
        versions.append(
                s.practice(), DefinitionTestFixtures.withCriteria(definition, "Show the expected result."), developer);
        assertThat(readiness.pending(pinned, occasion, selected(), current))
                .extracting(PracticeFacts::id)
                .containsExactly(practice());
    }

    @Test
    void shouldShowBesideAScanOnlyTheCurrentFileResultsOfItsLineage() {
        var withoutSetup = data.resultWithoutPerson(s, ResultOutcome.MET, now.minusSeconds(20));
        var ofSetup = data.resultInSetup(s, ResultOutcome.MET, now.minusSeconds(10), version(), setup, false);

        assertThat(results.findCurrentWithoutPersonFor(ws, List.of(item()), withoutSetup.getReviewId()))
                .extracting(Result::getId)
                .containsExactly(withoutSetup.getId());
        assertThat(results.findCurrentWithoutPersonFor(ws, List.of(item()), ofSetup.getReviewId()))
                .extracting(Result::getId)
                .containsExactly(ofSetup.getId());
    }

    @Test
    void shouldKeepOneOpenResultPerLineageWhenAnAccountIsAbsorbed() {
        var unclaimed = accounts.saveAndFlush(Account.unclaimed("Roster developer"));
        jdbc.sql("INSERT INTO membership(workspace_id,account_id,role) VALUES(:ws,:account,'MEMBER')")
                .param("ws", ws)
                .param("account", unclaimed.getId())
                .update();
        var asUnclaimed = new Scenario(s.workspace(), unclaimed, s.practice(), s.item());
        var older = data.result(asUnclaimed, ResultOutcome.MET, now.minusSeconds(30));
        var newer = data.result(s, ResultOutcome.MET, now.minusSeconds(20));
        var ofSetup = data.resultInSetup(s, ResultOutcome.MET, now.minusSeconds(40), version(), setup, true);

        absorption.absorb(developer, Objects.requireNonNull(unclaimed.getId()));

        assertThat(endReason(older)).isEqualTo(ResultEndReason.OUTRANKED.name());
        assertThat(endReason(newer)).isEqualTo("OPEN");
        assertThat(endReason(ofSetup))
                .as("the setup lineage's claim never overlapped")
                .isEqualTo("OPEN");
    }

    @Test
    void shouldLeaveASetupLineagesResultOutOfAStandingAndInTheListOfReviews() {
        var withoutSetup = data.result(s, ResultOutcome.MET, now.minusSeconds(20));
        var ofSetup = data.resultInSetup(s, ResultOutcome.NOT_MET, now.minusSeconds(10), version(), setup, true);

        assertThat(results.forDevelopersSince(ws, List.of(developer), Instant.EPOCH, false, false))
                .as("standings and the practice page read the no-setup lineage")
                .extracting(row -> row.id())
                .contains(withoutSetup.getId())
                .doesNotContain(ofSetup.getId());
        assertThat(results.forDevelopersSince(ws, List.of(developer), Instant.EPOCH, false, true))
                .as("the list of reviews reads every lineage")
                .extracting(row -> row.id())
                .contains(withoutSetup.getId(), ofSetup.getId());
    }

    @Test
    void shouldJudgeAtTheReadinessEdgeOnlyTheCurrentResultsOfTheRequestsLineage() {
        var withoutSetup = data.result(s, ResultOutcome.MET, now.minusSeconds(20));
        var ofSetup = data.resultInSetup(s, ResultOutcome.MET, now.minusSeconds(10), version(), setup, true);
        var pinned = ItemFixtures.snapshot(
                        new ItemRef(ws, item(), s.item().getKind(), s.item().getSourceId(), null, null), Map.of())
                .version(new ItemVersion(version(), null))
                .build();

        assertThat(readiness.currentness(eventRequest(setup), pinned))
                .as("a setup review does not skip a practice because the scan's lineage is current")
                .containsOnlyKeys(ofSetup.getId());
        assertThat(readiness.currentness(eventRequest(null), pinned)).containsOnlyKeys(withoutSetup.getId());
    }

    @Test
    void shouldListEachPendingAssignmentOnceWithTwoLineagesCurrent() {
        data.resultWithoutPerson(s, ResultOutcome.MET, now.minusSeconds(20));
        data.resultInSetup(s, ResultOutcome.MET, now.minusSeconds(10), version(), setup, false);
        var scan = data.activeReview(s, developer, ReviewStatus.QUEUED, now, null);
        var setupReview = data.activeReview(s, developer, ReviewStatus.QUEUED, now, null, setup);

        for (var review : List.of(scan, setupReview))
            assertThat(reviewItems.pending(ws, review.getId(), new UUID[0], PageRequest.of(0, 10)))
                    .extracting(ReviewItemRepository.PendingAssignment::getPracticeId)
                    .containsExactly(practice());
    }

    @Test
    void shouldOrderExecutablePracticesByTheirCurrentResultsInTheReviewsOwnLineage() {
        var review = data.activeReview(s, developer, ReviewStatus.QUEUED, now, null, setup);
        var version = Objects.requireNonNull(review.getItemVersion());
        var second = listAnotherPractice(review.getId(), version);
        // Without the lineage, both practices read as current, and the earlier verdict would come first.
        data.result(s, ResultOutcome.MET, now.minusSeconds(10), now.minusSeconds(10), version);
        data.resultInSetup(second, ResultOutcome.MET, now.minusSeconds(20), version, setup, true);

        assertThat(reviewItems.executablePracticeIds(ws, review.getId(), item()))
                .containsExactly(practice(), second.practice().getId());
    }

    @Test
    void shouldCountAPieceOfWorkOnceOnThePracticePage() {
        var withoutSetup = data.result(s, ResultOutcome.NOT_MET, now.minusSeconds(20));
        var ofSetup = data.resultInSetup(s, ResultOutcome.NOT_MET, now.minusSeconds(10), version(), setup, true);
        jdbc.sql("UPDATE review SET origin='EVENT',requested_by_id=NULL WHERE id IN (:ids)")
                .param("ids", List.of(withoutSetup.getReviewId(), ofSetup.getReviewId()))
                .update();

        assertThat(feedbackQueries.findPageSupport(ws, developer, practice(), Instant.EPOCH, ResultMarkKind.INCORRECT))
                .extracting(Result::getId)
                .containsExactly(withoutSetup.getId());
        assertThat(results.findLaterOpportunities(
                        ws, new Long[] {developer}, new Long[] {practice()}, Instant.EPOCH, now.plusSeconds(60)))
                .extracting(Result::getId)
                .containsExactly(withoutSetup.getId());
    }

    @Test
    void shouldListASetupLineagesResultOnlyOnItsOwnReviewsPage() {
        var withoutSetup = data.result(s, ResultOutcome.MET, now.minusSeconds(20));
        var ofSetup = data.resultInSetup(s, ResultOutcome.MET, now.minusSeconds(10), version(), setup, true);

        assertThat(results.list(ws, filter(null), ResultSort.NEWEST, false, PageRequest.of(0, 20)))
                .extracting(Result::getId)
                .containsExactly(withoutSetup.getId());
        assertThat(results.list(ws, filter(ofSetup.getReviewId()), ResultSort.NEWEST, false, PageRequest.of(0, 20)))
                .extracting(Result::getId)
                .containsExactly(ofSetup.getId());
    }

    @Test
    void shouldCompareProblemsOnlyWithAnEarlierResultOfTheSameLineage() {
        var earlier = data.result(s, ResultOutcome.NOT_MET, now.minusSeconds(30));
        results.endCurrent(ws, item(), ResultEndReason.WORK_CHANGED, now.minusSeconds(25));
        data.resultInSetup(s, ResultOutcome.NOT_MET, now.minusSeconds(20), version(), setup, true);
        var later = data.result(s, ResultOutcome.NOT_MET, now.minusSeconds(10));

        assertThat(results.findPreviousComparable(
                        ws, later.getId(), List.of(Objects.requireNonNull(later.getPracticeVersionId()))))
                .as("a scan compares with no setup review's result")
                .map(Result::getId)
                .contains(earlier.getId());
    }

    /** A review of the work in {@code lineage}, ordered at {@code orderedAt}, claimed through the writer. */
    private Result claim(Instant orderedAt, @Nullable UUID lineage) {
        var pending = admissions.pending(s, orderedAt, developer, version(), ReviewOrigin.REQUEST, lineage);
        return writer.write(
                ws,
                pending.review(),
                admissions.candidate(pending, ResultOutcome.MET),
                Instant.now(),
                CapturedTextProbe.NONE,
                null);
    }

    /** As {@code ReuseCandidateQuery} asks: a result of any version with the current version's review digest. */
    private Optional<Result> reuse(UUID reviewId, @Nullable String itemVersion) {
        long current = Objects.requireNonNull(s.practice().getCurrentVersion().getId());
        return results.findReuseCandidate(
                ws,
                reviewId,
                practice(),
                reviewDigests.withSameDigest(ws, current),
                item(),
                Objects.requireNonNull(itemVersion),
                developer);
    }

    private ReviewRequest eventRequest(@Nullable UUID lineage) {
        return ReviewRequest.builder()
                .workspaceId(ws)
                .itemId(item())
                .kind(ReviewKind.ITEM)
                .origin(ReviewOrigin.EVENT)
                .practiceIds(List.of())
                .setupId(lineage)
                .build();
    }

    /** Lists another practice of the workspace for the same work in {@code reviewId}. */
    private Scenario listAnotherPractice(UUID reviewId, String itemVersion) {
        var practice = versions.create(new PracticeVersionService.NewPractice(
                ws,
                "lineage-" + UUID.randomUUID().toString().substring(0, 8),
                s.item().getKind(),
                DefinitionTestFixtures.definition(),
                null,
                0,
                developer));
        var assignment = assignments
                .findByWorkspaceIdAndReviewIdAndPracticeId(ws, reviewId, practice())
                .orElseThrow();
        assignments.saveAndFlush(ReviewPractice.builder()
                .workspaceId(ws)
                .reviewId(reviewId)
                .practiceId(practice.getId())
                .practiceVersionId(practice.getCurrentVersion().getId())
                .level(PracticeLevel.ITEM)
                .status(ReviewPracticeStatus.QUEUED)
                .itemsListed(1)
                .listingComplete(true)
                .captureDecision(json.createObjectNode())
                .method(assignment.getMethod())
                .build());
        reviewItems.saveAndFlush(ReviewItem.builder()
                .workspaceId(ws)
                .reviewId(reviewId)
                .practiceId(practice.getId())
                .itemId(item())
                .itemKind(s.item().getKind().value())
                .itemPath(s.item().getPath())
                .itemVersion(itemVersion)
                .state(ReviewItemState.LISTED)
                .detail(json.createObjectNode().put("developerId", developer))
                .build());
        return new Scenario(s.workspace(), s.account(), practice, s.item());
    }

    private ResultQueryFilter filter(@Nullable UUID reviewId) {
        return new ResultQueryFilter(
                reviewId, item(), null, null, null, null, null, null, null, null, null, null, null);
    }

    /** The stored end reason, or OPEN, read past the persistence context that a native update leaves stale. */
    private String endReason(Result result) {
        return jdbc.sql("SELECT coalesce(end_reason,'OPEN') FROM result WHERE id=:id")
                .param("id", result.getId())
                .query(String.class)
                .single();
    }

    /** The scenario's practice as a review selects it, read again so that it carries the current version. */
    private List<PracticeFacts> selected() {
        return List.of(Objects.requireNonNull(
                practiceQueries.inUseById(ws, Set.of(practice())).get(practice())));
    }

    private long practice() {
        return Objects.requireNonNull(s.practice().getId());
    }

    private long item() {
        return Objects.requireNonNull(s.item().getId());
    }

    private static String version() {
        return "version-" + UUID.randomUUID();
    }
}

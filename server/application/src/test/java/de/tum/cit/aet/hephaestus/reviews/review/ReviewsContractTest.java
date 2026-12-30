package de.tum.cit.aet.hephaestus.reviews.review;

import static org.assertj.core.api.Assertions.assertThat;

import com.fasterxml.jackson.annotation.JsonInclude;
import de.tum.cit.aet.hephaestus.accounts.identity.spi.IntegrationKind;
import de.tum.cit.aet.hephaestus.accounts.identity.spi.ProviderReference;
import de.tum.cit.aet.hephaestus.practices.contract.PracticeLevel;
import de.tum.cit.aet.hephaestus.reviews.feedback.dto.ReviewFeedbackCountsDTO;
import de.tum.cit.aet.hephaestus.reviews.review.dto.ReviewChangeDTO;
import de.tum.cit.aet.hephaestus.reviews.review.dto.ReviewContentState;
import de.tum.cit.aet.hephaestus.reviews.review.dto.ReviewCostDTO;
import de.tum.cit.aet.hephaestus.reviews.review.dto.ReviewCoverageDTO;
import de.tum.cit.aet.hephaestus.reviews.review.dto.ReviewDetailDTO;
import de.tum.cit.aet.hephaestus.reviews.review.dto.ReviewDifference;
import de.tum.cit.aet.hephaestus.reviews.review.dto.ReviewItemCountsDTO;
import de.tum.cit.aet.hephaestus.reviews.review.dto.ReviewLiveDTO;
import de.tum.cit.aet.hephaestus.reviews.review.dto.ReviewLivePracticeDTO;
import de.tum.cit.aet.hephaestus.reviews.review.dto.ReviewPracticeDTO;
import de.tum.cit.aet.hephaestus.reviews.review.dto.ReviewPracticeStage;
import de.tum.cit.aet.hephaestus.reviews.review.dto.ReviewProgressDTO;
import de.tum.cit.aet.hephaestus.reviews.review.dto.ReviewResultCountsDTO;
import de.tum.cit.aet.hephaestus.reviews.review.dto.ReviewStage;
import de.tum.cit.aet.hephaestus.reviews.review.dto.ReviewSummaryDTO;
import de.tum.cit.aet.hephaestus.reviews.review.dto.ReviewUsageDTO;
import de.tum.cit.aet.hephaestus.reviews.review.schedule.dto.ReviewScheduleDTO;
import de.tum.cit.aet.hephaestus.reviews.spi.ReviewKind;
import de.tum.cit.aet.hephaestus.reviews.spi.ReviewOrigin;
import de.tum.cit.aet.hephaestus.reviews.spi.ReviewStatus;
import de.tum.cit.aet.hephaestus.reviews.spi.ReviewStopReason;
import de.tum.cit.aet.hephaestus.reviews.spi.ReviewVersionKind;
import de.tum.cit.aet.hephaestus.work.api.ItemRefDTO;
import de.tum.cit.aet.hephaestus.workspaces.spi.ReviewAudience;
import de.tum.cit.aet.hephaestus.workspaces.spi.ReviewCadence;
import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Instant;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/**
 * The Reviews contract of ADR 0167 as JSON: the read model of a requested and a scheduled review, for a
 * repository at a commit and for a board. {@code reviews-contract.json} holds it. A change to it is a change of the
 * contract.
 */
@Tag("unit")
class ReviewsContractTest {
    private static final String FIXTURE = "/contracts/reviews/reviews-contract.json";

    /** As the application's mapper (application.yml): absent values are left out unless a DTO always includes them. */
    private static final JsonMapper JSON = JsonMapper.builder()
            .changeDefaultPropertyInclusion(inclusion -> inclusion.withValueInclusion(JsonInclude.Include.NON_NULL))
            .build();

    private static final UUID VERSION = UUID.fromString("0e510000-0000-4000-8000-000000000003");
    private static final String COMMIT = "4f9c2e1b7a3d5e6f8091a2b3c4d5e6f708192a3b";

    @Test
    void shouldSerializeTheReadModelOfEachKindOfItemAndOriginAsTheFixtureHoldsThem() throws IOException {
        // Parsed back from its text, as a client reads it: a tree built from values keeps a long as a long node.
        var actual = JSON.readTree(JSON.writeValueAsString(contract()));
        var expected = fixture();
        if (!actual.equals(expected)) {
            // The new shape beside the build, to compare with the fixture or to replace it after a reviewed change.
            var written = Path.of("build", "contracts", "reviews-contract.actual.json");
            Files.createDirectories(Objects.requireNonNull(written.getParent()));
            Files.writeString(written, JSON.writerWithDefaultPrettyPrinter().writeValueAsString(actual));
        }
        // A JsonNode is also an Iterable, so AssertJ cannot choose an assertion for it; the trees compare by equals.
        assertThat(actual.equals(expected))
                .as("the contract as serialized, beside the build")
                .isTrue();
    }

    /** The fixture's reviews are closed and none is a trial, so these hold for every entry, as on the server. */
    @Test
    void shouldHoldOnlyValuesThatAClosedReviewCanProduce() throws IOException {
        List<String> impossible = new ArrayList<>();
        for (var schedule : fixture().get("schedules"))
            if (!schedule.get("itemKind").asString().equals("scm.repository"))
                impossible.add("schedule itemKind " + schedule.get("itemKind"));
        for (var review : fixture().get("reviews").properties()) {
            var summary = review.getValue().get("summary");
            var kind = summary.get("item").get("kind").asString();
            if (!List.of("scm.repository", "scm.pull_request", "design.board").contains(kind))
                impossible.add(review.getKey() + " item kind " + kind);
            if (summary.get("kind").asString().equals("SCAN")
                    && !summary.get("progress").isNull()) impossible.add(review.getKey() + ": a scan has no progress");
            if (!summary.get("contentState").asString().equals("SHOWN")) {
                // A read that does not show the content sends no practice and no count of outcomes, never zeros.
                if (!summary.get("practices").isEmpty()
                        || !summary.get("results").isNull())
                    impossible.add(review.getKey() + ": a review whose content is not shown has outcomes");
                continue;
            }
            boolean personal = summary.get("audience").asString().equals("PERSONAL");
            // A personal review keeps its practices and leaves out every count of outcomes.
            for (var practice : summary.get("practices"))
                if (practice.get("results").isNull() != personal)
                    impossible.add(review.getKey() + ": only a personal review leaves out a practice's outcomes");
            if (summary.get("results").isNull() != personal)
                impossible.add(review.getKey() + ": only a personal review leaves out its outcomes");
            for (var outcome : List.of("met", "notMet", "doesNotApply", "couldNotDetermine")) {
                if (personal) break;
                int sum = 0;
                for (var practice : summary.get("practices"))
                    sum += practice.get("results").get(outcome).asInt();
                if (sum != summary.get("results").get(outcome).asInt())
                    impossible.add(review.getKey() + " results." + outcome + " is not the sum of its practices");
            }
            for (var coverage : summary.get("coverage"))
                impossible.addAll(
                        impossible(review.getKey() + " " + coverage.get("level").asString(), coverage.get("counts")));
            for (var practice : summary.get("practices"))
                impossible.addAll(impossible(
                        review.getKey() + " " + practice.get("practiceSlug").asString(), practice.get("itemCounts")));
        }
        assertThat(impossible).isEmpty();
    }

    /**
     * In a closed review that is no trial, each planned pair is reviewed, withheld or not reviewed.
     */
    private static List<String> impossible(String where, JsonNode counts) {
        int accounted = counts.get("reviewed").asInt()
                + counts.get("withheld").asInt()
                + counts.get("notReviewed").asInt();
        boolean possible = counts.get("listed").asInt() == accounted;
        return possible ? List.of() : List.of(where + ": " + counts);
    }

    @Test
    void shouldSumCoverageWithinEachLevelAndNeverAcrossLevels() {
        var files = practice("tests-cover-changes", PracticeLevel.MEMBER, counts(40, 36, 1, 3));
        var moreFiles = practice("no-secrets-in-code", PracticeLevel.MEMBER, counts(40, 40, 0, 0));
        var repository = practice("ci-runs-the-tests", PracticeLevel.ITEM, counts(1, 1, 0, 0));

        assertThat(ReviewSummaryQueryService.coverage(List.of(files, repository, moreFiles)))
                .containsExactly(
                        new ReviewCoverageDTO(PracticeLevel.ITEM, counts(1, 1, 0, 0)),
                        new ReviewCoverageDTO(PracticeLevel.MEMBER, counts(80, 76, 1, 3)));
    }

    @Test
    void shouldGiveAScanOrTrialToAdminsAndAnyOtherReviewToAPerson() {
        assertThat(DefaultAudience.of(ReviewKind.SCAN)).isEqualTo(ReviewAudience.OPERATIONAL);
        assertThat(DefaultAudience.of(ReviewKind.TRIAL)).isEqualTo(ReviewAudience.OPERATIONAL);
        assertThat(DefaultAudience.of(ReviewKind.ITEM)).isEqualTo(ReviewAudience.PERSONAL);
        assertThat(ReviewVersionKind.of(ReviewKind.SCAN)).isEqualTo(ReviewVersionKind.REPOSITORY_COMMIT);
    }

    private static JsonNode fixture() throws IOException {
        try (InputStream in = Objects.requireNonNull(ReviewsContractTest.class.getResourceAsStream(FIXTURE))) {
            return JSON.readTree(new String(in.readAllBytes(), StandardCharsets.UTF_8));
        }
    }

    private static Map<String, Object> contract() {
        var requested = repositoryReview(
                "aaaa0000-0000-4000-8000-000000000011", ReviewOrigin.REQUEST, ReviewStatus.COMPLETE, null);
        var scheduled = repositoryReview(
                "aaaa0000-0000-4000-8000-000000000012",
                ReviewOrigin.SCHEDULE,
                ReviewStatus.PARTIAL,
                new ReviewChangeDTO(requested.summary().id(), ReviewDifference.SAME, ReviewDifference.SAME));
        Map<String, Object> reviews = new LinkedHashMap<>();
        reviews.put("repositoryCommitRequest", requested);
        reviews.put("repositoryCommitSchedule", scheduled);
        reviews.put("itemRevisionOlder", olderItemReview());
        reviews.put("boardHidden", hidden(boardReview("bbbb0000-0000-4000-8000-000000000021", ReviewStatus.COMPLETE)));
        reviews.put("boardRefused", hidden(refusedReview()));
        return Map.of("reviews", reviews, "schedules", List.of(recurringCheck()));
    }

    /** A review of one repository commit: file practices and a repository-level CI practice. */
    private static ReviewCase repositoryReview(
            String id, ReviewOrigin origin, ReviewStatus status, @Nullable ReviewChangeDTO change) {
        boolean partial = status == ReviewStatus.PARTIAL;
        var practices = List.of(
                practice(
                        "tests-cover-changes",
                        PracticeLevel.MEMBER,
                        counts(40, partial ? 37 : 40, 0, partial ? 3 : 0),
                        new ReviewResultCountsDTO(partial ? 30 : 33, 4, 2, 1)),
                practice("ci-runs-the-tests", PracticeLevel.ITEM, counts(1, 1, 0, 0)));
        var repository = new ItemRefDTO(
                "4711",
                "scm.repository",
                null,
                null,
                new ProviderReference.Visible(
                        "AVAILABLE",
                        "4711",
                        "scm.repository",
                        ProviderReference.Origin.connection(1L, IntegrationKind.GITHUB, null),
                        new ProviderReference.Noun("work", "work"),
                        "acme/shop",
                        "acme/shop",
                        null,
                        null,
                        null,
                        null,
                        null,
                        null));
        return detail(
                id,
                ReviewKind.SCAN,
                repository,
                COMMIT,
                origin,
                status,
                ReviewVersionKind.REPOSITORY_COMMIT,
                practices,
                change,
                ReviewAudience.OPERATIONAL);
    }

    /** A request on the first day; the scheduled review of the same commit on the next. */
    private static Instant created(ReviewOrigin origin) {
        return Instant.parse(origin == ReviewOrigin.SCHEDULE ? "2026-12-02T09:00:00Z" : "2026-12-01T09:00:00Z");
    }

    /** A review of one board that a member sent. */
    private static ReviewCase boardReview(String id, ReviewStatus status) {
        var board = new ItemRefDTO(
                "9001",
                "design.board",
                null,
                null,
                new ProviderReference.Visible(
                        "AVAILABLE",
                        "9001",
                        "design.board",
                        ProviderReference.Origin.connection(1L, IntegrationKind.FIGMA, null),
                        new ProviderReference.Noun("work", "work"),
                        "Checkout flow",
                        "Checkout flow",
                        null,
                        null,
                        null,
                        null,
                        null,
                        null));
        return detail(
                id,
                ReviewKind.ITEM,
                board,
                VERSION.toString(),
                ReviewOrigin.REQUEST,
                status,
                ReviewVersionKind.SUBMITTED_VERSION,
                List.of(practice("flows-name-their-goal", PracticeLevel.ITEM, counts(1, 1, 0, 0))),
                null,
                ReviewAudience.BOARD);
    }

    /**
     * A board request that the workspace's rule did not permit: it ends cancelled with that reason, with its practice withheld,
     * no observation and no usage.
     */
    private static ReviewCase refusedReview() {
        var refused = boardReview("bbbb0000-0000-4000-8000-000000000024", ReviewStatus.CANCELLED);
        var s = refused.summary();
        var practices = List.of(new ReviewPracticeDTO(
                "flows-name-their-goal",
                "flows-name-their-goal",
                "1",
                1,
                ReviewPracticeStage.WITHHELD,
                ReviewStopReason.BOARD_REVIEWS_OFF.name(),
                counts(1, 0, 1, 0),
                new ReviewResultCountsDTO(0, 0, 0, 0),
                PracticeLevel.ITEM));
        var summary = new ReviewSummaryDTO(
                s.id(),
                s.contentState(),
                s.kind(),
                s.item(),
                s.itemVersion(),
                s.origin(),
                ReviewStatus.CANCELLED,
                s.createdAt(),
                s.completedAt(),
                // No observation, so no seal.
                null,
                s.startedBy(),
                s.batchId(),
                s.orderedAt(),
                ReviewStopReason.BOARD_REVIEWS_OFF,
                practices,
                total(practices),
                s.feedback(),
                s.feedbackAfterReview(),
                s.jobCount(),
                0,
                null,
                s.progress(),
                s.versionKind(),
                s.audience(),
                ReviewSummaryQueryService.coverage(practices),
                null);
        return new ReviewCase(
                summary,
                detailOf(summary, new ReviewCostDTO(null, true, false), new ReviewUsageDTO(0, 0, 0, List.of())));
    }

    /** An event review of a pull request. */
    private static ReviewCase olderItemReview() {
        var pullRequest = new ItemRefDTO(
                "5150",
                "scm.pull_request",
                "4711",
                null,
                new ProviderReference.Visible(
                        "AVAILABLE",
                        "5150",
                        "scm.pull_request",
                        ProviderReference.Origin.connection(1L, IntegrationKind.GITHUB, null),
                        new ProviderReference.Noun("work", "work"),
                        "acme/shop#42",
                        "Pay with a saved card",
                        null,
                        null,
                        null,
                        null,
                        null,
                        null));
        return detail(
                "cccc0000-0000-4000-8000-000000000031",
                ReviewKind.ITEM,
                pullRequest,
                COMMIT,
                ReviewOrigin.EVENT,
                ReviewStatus.COMPLETE,
                ReviewVersionKind.ITEM_REVISION,
                List.of(practice("small-pull-requests", PracticeLevel.ITEM, counts(1, 1, 0, 0), null)),
                null,
                ReviewAudience.PERSONAL);
    }

    /** Today's recurring check. */
    private static ReviewScheduleDTO recurringCheck() {
        return new ReviewScheduleDTO(
                "scm.repository",
                ReviewCadence.WEEKLY,
                null,
                true,
                "25.00",
                UUID.fromString("dddd0000-0000-4000-8000-000000000041"),
                "3",
                Instant.parse("2026-12-07T02:00:00Z"),
                Instant.parse("2026-11-30T02:00:00Z"),
                null,
                Instant.parse("2026-11-02T10:00:00Z"),
                Instant.parse("2026-11-02T10:00:00Z"));
    }

    /** One review as its history entry and as its detail. */
    private record ReviewCase(ReviewSummaryDTO summary, ReviewDetailDTO detail) {}

    /** {@code shown} as a shared page reads a board review. Status, times, cost and coverage stay. */
    private static ReviewCase hidden(ReviewCase shown) {
        var s = shown.summary();
        var summary = new ReviewSummaryDTO(
                s.id(),
                ReviewContentState.HIDDEN,
                s.kind(),
                ReviewContentStates.withheld(s.item()),
                null,
                s.origin(),
                s.status(),
                s.createdAt(),
                s.completedAt(),
                s.sealedAt(),
                null,
                s.batchId(),
                s.orderedAt(),
                s.stopReason(),
                List.of(),
                null,
                s.feedback(),
                s.feedbackAfterReview(),
                s.jobCount(),
                s.activeJobCount(),
                s.model(),
                s.progress(),
                s.versionKind(),
                s.audience(),
                s.coverage(),
                null);
        return new ReviewCase(
                summary, detailOf(summary, shown.detail().cost(), shown.detail().usage()));
    }

    private static ReviewCase detail(
            String id,
            ReviewKind kind,
            ItemRefDTO item,
            String itemVersion,
            ReviewOrigin origin,
            ReviewStatus status,
            ReviewVersionKind versionKind,
            List<ReviewPracticeDTO> practices,
            @Nullable ReviewChangeDTO change,
            ReviewAudience audience) {
        var summary = new ReviewSummaryDTO(
                UUID.fromString(id),
                ReviewContentState.SHOWN,
                kind,
                item,
                itemVersion,
                origin,
                status,
                created(origin),
                created(origin).plusSeconds(1_200),
                // The first observation.
                created(origin).plusSeconds(600),
                null,
                null,
                created(origin),
                status == ReviewStatus.PARTIAL ? ReviewStopReason.BUDGET : null,
                practices,
                total(practices),
                ReviewFeedbackCountsDTO.NONE,
                null,
                practices.size(),
                0,
                "review-model",
                // The server reports the progress of an item review only (ReviewProgressService).
                kind == ReviewKind.SCAN
                        ? null
                        : new ReviewProgressDTO(practices.size(), practices.size(), false, ReviewStage.READY),
                versionKind,
                audience,
                ReviewSummaryQueryService.coverage(practices),
                change);
        var usage = audience == ReviewAudience.PERSONAL ? null : new ReviewUsageDTO(12, 48_000, 3_200, List.of());
        return new ReviewCase(summary, detailOf(summary, new ReviewCostDTO("0.42", true, false), usage));
    }

    private static ReviewDetailDTO detailOf(
            ReviewSummaryDTO summary, ReviewCostDTO cost, @Nullable ReviewUsageDTO usage) {
        return new ReviewDetailDTO(
                summary.id(),
                summary.contentState(),
                summary.kind(),
                summary.item(),
                summary.itemVersion(),
                summary.origin(),
                summary.status(),
                summary.createdAt(),
                summary.completedAt(),
                summary.sealedAt(),
                summary.startedBy(),
                null,
                summary.batchId(),
                summary.orderedAt(),
                summary.stopReason(),
                summary.practices(),
                summary.results(),
                summary.feedback(),
                summary.feedbackAfterReview(),
                summary.jobCount(),
                summary.activeJobCount(),
                summary.model(),
                null,
                cost,
                usage,
                null,
                summary.progress(),
                summary.versionKind(),
                summary.audience(),
                summary.coverage(),
                summary.change(),
                live(summary),
                List.of(),
                List.of(),
                List.of());
    }

    /** A review whose content is not shown gives its status only, and a personal one gives no count. */
    private static ReviewLiveDTO live(ReviewSummaryDTO summary) {
        boolean shown = summary.contentState() == ReviewContentState.SHOWN;
        boolean counted = summary.audience() != ReviewAudience.PERSONAL;
        return new ReviewLiveDTO(
                summary.status(),
                false,
                shown ? summary.stopReason() : null,
                summary.practices().stream()
                        .map(p -> new ReviewLivePracticeDTO(
                                p.practiceSlug(),
                                p.practiceName(),
                                p.status(),
                                p.reason(),
                                counted ? p.itemCounts().listed() : null,
                                counted
                                        ? p.itemCounts().reviewed()
                                                + p.itemCounts().withheld()
                                                + p.itemCounts().notReviewed()
                                        : null))
                        .toList(),
                null);
    }

    /** A practice whose every reviewed pair is Met. */
    private static ReviewPracticeDTO practice(String slug, PracticeLevel level, ReviewItemCountsDTO counts) {
        return practice(slug, level, counts, new ReviewResultCountsDTO(counts.reviewed(), 0, 0, 0));
    }

    private static ReviewPracticeDTO practice(
            String slug, PracticeLevel level, ReviewItemCountsDTO counts, @Nullable ReviewResultCountsDTO results) {
        return new ReviewPracticeDTO(slug, slug, "1", 1, ReviewPracticeStage.DONE, null, counts, results, level);
    }

    /** The outcomes of a review, the sum of its practices' outcomes; null where a personal review leaves them out. */
    private static @Nullable ReviewResultCountsDTO total(List<ReviewPracticeDTO> practices) {
        int met = 0;
        int notMet = 0;
        int doesNotApply = 0;
        int couldNotDetermine = 0;
        for (var practice : practices) {
            var results = practice.results();
            if (results == null) return null;
            met += results.met();
            notMet += results.notMet();
            doesNotApply += results.doesNotApply();
            couldNotDetermine += results.couldNotDetermine();
        }
        return new ReviewResultCountsDTO(met, notMet, doesNotApply, couldNotDetermine);
    }

    private static ReviewItemCountsDTO counts(int listed, int reviewed, int withheld, int notReviewed) {
        return new ReviewItemCountsDTO(listed, reviewed, withheld, notReviewed);
    }
}

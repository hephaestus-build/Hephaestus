package de.tum.cit.aet.hephaestus.reviews.review;

import static org.assertj.core.api.Assertions.assertThat;

import com.fasterxml.jackson.annotation.JsonInclude;
import de.tum.cit.aet.hephaestus.accounts.identity.spi.IntegrationKind;
import de.tum.cit.aet.hephaestus.accounts.identity.spi.ProviderReference;
import de.tum.cit.aet.hephaestus.reviews.feedback.dto.ReviewFeedbackCountsDTO;
import de.tum.cit.aet.hephaestus.reviews.review.dto.ReviewContentState;
import de.tum.cit.aet.hephaestus.reviews.review.dto.ReviewCostDTO;
import de.tum.cit.aet.hephaestus.reviews.review.dto.ReviewDetailDTO;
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

/** The JSON read model of pull request and board reviews and a recurring check (ADR 0167). */
@Tag("unit")
class ReviewsContractTest {
    private static final String FIXTURE = "/contracts/reviews/reviews-contract.json";

    /** As the application's mapper (application.yml): absent values are left out unless a DTO always includes them. */
    private static final JsonMapper JSON = JsonMapper.builder()
            .changeDefaultPropertyInclusion(inclusion -> inclusion.withValueInclusion(JsonInclude.Include.NON_NULL))
            .build();

    private static final UUID VERSION = UUID.fromString("0e510000-0000-4000-8000-000000000003");
    private static final Instant CREATED = Instant.parse("2026-12-01T09:00:00Z");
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
            if (!schedule.get("itemKind").asString().equals("scm.pull_request"))
                impossible.add("schedule itemKind " + schedule.get("itemKind"));
        for (var review : fixture().get("reviews").properties()) {
            var summary = review.getValue().get("summary");
            var kind = summary.get("item").get("kind").asString();
            if (!List.of("scm.pull_request", "design.board").contains(kind))
                impossible.add(review.getKey() + " item kind " + kind);
            if (!summary.get("contentState").asString().equals("SHOWN")) {
                // A read that does not show the content sends no practice and no count of outcomes, never zeros.
                if (!summary.get("practices").isEmpty()
                        || !summary.get("results").isNull())
                    impossible.add(review.getKey() + ": a review whose content is not shown has outcomes");
                continue;
            }
            if (!summary.get("audience").asString().equals("PERSONAL"))
                impossible.add(review.getKey() + ": expected a personal review");
            if (summary.get("practices").isEmpty() || !summary.get("results").isNull())
                impossible.add(review.getKey() + ": a personal review keeps its practices and leaves out counts");
            for (var practice : summary.get("practices"))
                if (!practice.get("results").isNull())
                    impossible.add(review.getKey() + ": a personal review leaves out practice outcomes");
        }
        assertThat(impossible).isEmpty();
    }

    @Test
    void shouldGiveATrialToAdminsAndAnItemReviewToAPerson() {
        assertThat(DefaultAudience.of(ReviewKind.TRIAL)).isEqualTo(ReviewAudience.OPERATIONAL);
        assertThat(DefaultAudience.of(ReviewKind.ITEM)).isEqualTo(ReviewAudience.PERSONAL);
    }

    private static JsonNode fixture() throws IOException {
        try (InputStream in = Objects.requireNonNull(ReviewsContractTest.class.getResourceAsStream(FIXTURE))) {
            return JSON.readTree(new String(in.readAllBytes(), StandardCharsets.UTF_8));
        }
    }

    private static Map<String, Object> contract() {
        Map<String, Object> reviews = new LinkedHashMap<>();
        reviews.put("itemRevisionOlder", olderItemReview());
        reviews.put("boardHidden", hidden(boardReview("bbbb0000-0000-4000-8000-000000000021", ReviewStatus.COMPLETE)));
        reviews.put("boardRefused", hidden(refusedReview()));
        return Map.of("reviews", reviews, "schedules", List.of(recurringCheck()));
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
                List.of(practice("flows-name-their-goal", new ReviewResultCountsDTO(1, 0, 0, 0))),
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
                new ReviewResultCountsDTO(0, 0, 0, 0)));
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
                s.audience());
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
                List.of(practice("small-pull-requests", null)),
                ReviewAudience.PERSONAL);
    }

    /** Today's recurring check. */
    private static ReviewScheduleDTO recurringCheck() {
        return new ReviewScheduleDTO(
                "scm.pull_request",
                ReviewCadence.WEEKLY,
                7,
                true,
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

    /** {@code shown} as a shared page reads a board review. Status, times and cost stay. */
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
                s.audience());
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
            ReviewAudience audience) {
        var summary = new ReviewSummaryDTO(
                UUID.fromString(id),
                ReviewContentState.SHOWN,
                kind,
                item,
                itemVersion,
                origin,
                status,
                CREATED,
                CREATED.plusSeconds(1_200),
                // The first observation.
                CREATED.plusSeconds(600),
                null,
                null,
                CREATED,
                null,
                practices,
                total(practices),
                ReviewFeedbackCountsDTO.NONE,
                null,
                practices.size(),
                0,
                "review-model",
                new ReviewProgressDTO(practices.size(), practices.size(), false, ReviewStage.READY),
                versionKind,
                audience);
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
                summary.progress(),
                summary.versionKind(),
                summary.audience(),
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
                                counted ? 1 : null,
                                counted ? 1 : null))
                        .toList(),
                null);
    }

    private static ReviewPracticeDTO practice(String slug, @Nullable ReviewResultCountsDTO results) {
        return new ReviewPracticeDTO(slug, slug, "1", 1, ReviewPracticeStage.DONE, null, results);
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
}

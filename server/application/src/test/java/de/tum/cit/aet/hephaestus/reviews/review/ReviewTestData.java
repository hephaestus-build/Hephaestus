package de.tum.cit.aet.hephaestus.reviews.review;

import de.tum.cit.aet.hephaestus.practices.spi.ReviewPracticeQueries.PracticeFacts;
import de.tum.cit.aet.hephaestus.practices.spi.ReviewPracticeQueries.PracticeVersionFacts;
import de.tum.cit.aet.hephaestus.practices.version.DefinitionTestFixtures;
import de.tum.cit.aet.hephaestus.practices.version.PracticeDefinition;
import de.tum.cit.aet.hephaestus.reviews.model.Result;
import de.tum.cit.aet.hephaestus.reviews.result.Freshness;
import de.tum.cit.aet.hephaestus.reviews.result.ResultTestFixtures;
import de.tum.cit.aet.hephaestus.reviews.result.ResultView;
import de.tum.cit.aet.hephaestus.reviews.review.model.Review;
import de.tum.cit.aet.hephaestus.reviews.spi.ResultOutcome;
import de.tum.cit.aet.hephaestus.reviews.spi.ReviewKind;
import de.tum.cit.aet.hephaestus.reviews.spi.ReviewOrigin;
import de.tum.cit.aet.hephaestus.reviews.spi.ReviewStatus;
import de.tum.cit.aet.hephaestus.reviews.spi.Severity;
import de.tum.cit.aet.hephaestus.work.api.ItemRefDTO;
import de.tum.cit.aet.hephaestus.work.spi.ItemKind;
import java.time.Instant;
import java.util.UUID;
import tools.jackson.databind.json.JsonMapper;

public final class ReviewTestData {
    private ReviewTestData() {}

    public static PracticeFacts practice(long workspaceId, long practiceId, String slug) {
        return practice(workspaceId, practiceId, slug, DefinitionTestFixtures.definition());
    }

    public static PracticeFacts practice(
            long workspaceId, long practiceId, String slug, PracticeDefinition definition) {
        return practice(workspaceId, practiceId, slug, definition, new ItemKind("scm.pull_request"));
    }

    public static PracticeFacts practice(
            long workspaceId, long practiceId, String slug, PracticeDefinition definition, ItemKind kind) {
        var version = new PracticeVersionFacts(
                workspaceId,
                practiceId + 1000,
                practiceId,
                slug,
                1,
                definition.name(),
                "v6:" + "a".repeat(64),
                practiceId + 1000,
                new JsonMapper().valueToTree(definition));
        return new PracticeFacts(workspaceId, practiceId, slug, kind, 0, null, version, false, null);
    }

    /** The same practice after an admin stopped it. */
    public static PracticeFacts stopped(PracticeFacts practice) {
        return new PracticeFacts(
                practice.workspaceId(),
                practice.id(),
                practice.slug(),
                practice.kind(),
                practice.position(),
                practice.group(),
                practice.current(),
                true,
                Instant.EPOCH);
    }

    public static ResultView view(long itemId, UUID reviewId, Instant at, ItemKind kind, ResultOutcome outcome) {
        var practice = practice(1, 1, "test-practice");
        var version = practice.current();
        var review = Review.builder()
                .id(reviewId)
                .workspaceId(1)
                .itemId(itemId)
                .kind(ReviewKind.ITEM)
                .origin(ReviewOrigin.EVENT)
                .eventId(UUID.randomUUID())
                .status(ReviewStatus.COMPLETE)
                .itemVersion("version-1")
                .orderedAt(at)
                .createdAt(at)
                .completedAt(at)
                .build();
        var result = Result.builder()
                .id(UUID.randomUUID())
                .workspaceId(1)
                .reviewId(reviewId)
                .practiceId(1)
                .practiceVersionId(version.id())
                .itemId(itemId)
                .itemVersion("version-1")
                .developerId(7L)
                .outcome(outcome)
                .severity(outcome == ResultOutcome.NOT_MET ? Severity.MAJOR : null)
                .recordedAt(at)
                .build();
        var item = new ItemRefDTO(
                Long.toString(itemId),
                kind.value(),
                null,
                null,
                "Work " + itemId,
                "Work " + itemId,
                null,
                null,
                null,
                null);
        return new ResultView(
                result.facts(),
                practice,
                version,
                review,
                item,
                ResultTestFixtures.fixedFreshness(Freshness.current(null)),
                null);
    }
}

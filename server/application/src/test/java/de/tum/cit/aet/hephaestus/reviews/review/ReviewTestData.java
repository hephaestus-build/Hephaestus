package de.tum.cit.aet.hephaestus.reviews.review;

import de.tum.cit.aet.hephaestus.accounts.identities.spi.ProviderReference;
import de.tum.cit.aet.hephaestus.context.entities.items.spi.ItemKind;
import de.tum.cit.aet.hephaestus.context.queries.ItemRefDTO;
import de.tum.cit.aet.hephaestus.learning.spi.PracticeKind;
import de.tum.cit.aet.hephaestus.learning.spi.ReviewPracticeQueries.PracticeFacts;
import de.tum.cit.aet.hephaestus.learning.spi.ReviewPracticeQueries.PracticeVersionFacts;
import de.tum.cit.aet.hephaestus.learning.version.DefinitionTestFixtures;
import de.tum.cit.aet.hephaestus.learning.version.PracticeDefinition;
import de.tum.cit.aet.hephaestus.reviews.checks.Freshness;
import de.tum.cit.aet.hephaestus.reviews.checks.model.ReviewCheck;
import de.tum.cit.aet.hephaestus.reviews.checks.spi.CheckOutcome;
import de.tum.cit.aet.hephaestus.reviews.checks.spi.ReviewOrigin;
import de.tum.cit.aet.hephaestus.reviews.review.spi.ReviewStatus;
import de.tum.cit.aet.hephaestus.reviews.runs.checks.CheckTestFixtures;
import de.tum.cit.aet.hephaestus.reviews.runs.checks.CheckView;
import de.tum.cit.aet.hephaestus.reviews.runs.model.Review;
import de.tum.cit.aet.hephaestus.reviews.runs.spi.ReviewKind;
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
        return practice(workspaceId, practiceId, slug, definition, new ItemKind("github.pull_request"));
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
        return new PracticeFacts(
                workspaceId, practiceId, slug, new PracticeKind(kind.common()), 0, null, version, false, null);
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

    public static CheckView view(long itemId, UUID reviewId, Instant at, ItemKind kind, CheckOutcome outcome) {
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
        var check = ReviewCheck.builder()
                .id(UUID.randomUUID())
                .workspaceId(1)
                .reviewId(reviewId)
                .practiceId(1)
                .practiceVersionId(version.id())
                .itemId(itemId)
                .revision("version-1")
                .aboutAccountId(7L)
                .aboutRole("AUTHOR")
                .outcome(outcome)
                .recordedAt(at)
                .build();
        var item = new ItemRefDTO(Long.toString(itemId), kind.value(), null, null, ProviderReference.UNAVAILABLE);
        return new CheckView(
                check.facts(),
                practice,
                version,
                review,
                item,
                CheckTestFixtures.fixedFreshness(Freshness.current(null)),
                null);
    }
}

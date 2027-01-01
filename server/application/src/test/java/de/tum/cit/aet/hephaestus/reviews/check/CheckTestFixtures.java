package de.tum.cit.aet.hephaestus.reviews.check;

import de.tum.cit.aet.hephaestus.reviews.model.ReviewCheck;
import de.tum.cit.aet.hephaestus.reviews.model.CheckFacts;
import java.util.Collection;
import java.util.HashMap;
import java.util.List;
import java.util.UUID;
import org.jspecify.annotations.Nullable;

public final class CheckTestFixtures {
    private CheckTestFixtures() {}

    public static ReviewCheck.ReviewCheckBuilder resultBuilder(ReviewCheck row) {
        return ReviewCheck.builder()
                .id(row.getId())
                .workspaceId(row.getWorkspaceId())
                .reviewId(row.getReviewId())
                .practiceId(row.getPracticeId())
                .practiceVersionId(row.getPracticeVersionId())
                .itemId(row.getItemId())
                .itemKind(row.getItemKind())
                .revision(row.getRevision())
                .aboutAccountId(row.getAboutAccountId())
                .aboutRole(row.getAboutRole())
                .targetId(row.getTargetId())
                .workflowKey(row.getWorkflowKey())
                .workflowVersionId(row.getWorkflowVersionId())
                .outcome(row.getOutcome())
                .summary(row.getSummary())
                .explanation(row.getExplanation())
                .warrants(row.getWarrants())
                .exampleNote(row.getExampleNote())
                .evidenceCopyId(row.getEvidenceCopyId())
                .recordedSourceKinds(row.getRecordedSourceKinds())
                .facts(row.getFacts())
                .evidenceVersion(row.getEvidenceVersion())
                .recordedAt(row.getRecordedAt());
    }

    /** The facts of each of {@code rows}, as a read of checks passes them on. */
    public static List<CheckFacts> facts(Collection<ReviewCheck> rows) {
        return rows.stream().map(ReviewCheck::facts).toList();
    }

    /** A freshness handle that answers {@code freshness} for every check, for a view built without a read. */
    public static SourceFreshness fixedFreshness(Freshness freshness) {
        return new SourceFreshness(rows -> {
            var all = new HashMap<UUID, Freshness>();
            rows.forEach(row -> all.put(row.id(), freshness));
            return all;
        });
    }

    /** {@code facts} of the same check on another work item. */
    public static CheckFacts onItem(CheckFacts f, long itemId) {
        return copy(f, itemId, f.practiceVersionId(), f.migratedHistory(), f.sourceKinds());
    }

    /** {@code facts} of the same check recorded before the current check model. */
    public static CheckFacts migrated(CheckFacts f) {
        return copy(f, f.itemId(), f.practiceVersionId(), true, f.sourceKinds());
    }

    /** {@code facts} of the same check, recorded under no practice version. */
    public static CheckFacts withoutPracticeVersion(CheckFacts f) {
        return copy(f, f.itemId(), null, f.migratedHistory(), f.sourceKinds());
    }

    /** {@code facts} as a history read loads a row that recorded no source kinds. */
    public static CheckFacts withoutSourceKinds(CheckFacts f) {
        return withSourceKinds(f, null);
    }

    /** {@code facts} of the same check that consulted {@code sourceKinds}. */
    public static CheckFacts withSourceKinds(CheckFacts f, @Nullable List<String> sourceKinds) {
        return copy(f, f.itemId(), f.practiceVersionId(), f.migratedHistory(), sourceKinds);
    }

    private static CheckFacts copy(
            CheckFacts f,
            long itemId,
            @Nullable Long practiceVersionId,
            boolean migratedHistory,
            @Nullable List<String> sourceKinds) {
        return new CheckFacts(
                f.id(),
                f.workspaceId(),
                f.reviewId(),
                f.practiceId(),
                practiceVersionId,
                itemId,
                f.revision(),
                f.about(),
                f.outcome(),
                f.summary(),
                migratedHistory,
                f.recordedAt(),
                f.hasExplanation(),
                sourceKinds);
    }
}

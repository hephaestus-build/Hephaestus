package de.tum.cit.aet.hephaestus.reviews.result;

import de.tum.cit.aet.hephaestus.reviews.model.Result;
import de.tum.cit.aet.hephaestus.reviews.model.ResultFacts;
import java.util.Collection;
import java.util.HashMap;
import java.util.List;
import java.util.UUID;
import org.jspecify.annotations.Nullable;

public final class ResultTestFixtures {
    private ResultTestFixtures() {}

    public static Result.ResultBuilder resultBuilder(Result row) {
        return Result.builder()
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

    /** The facts of each of {@code rows}, as a read of results passes them on. */
    public static List<ResultFacts> facts(Collection<Result> rows) {
        return rows.stream().map(Result::facts).toList();
    }

    /** A freshness handle that answers {@code freshness} for every result, for a view built without a read. */
    public static SourceFreshness fixedFreshness(Freshness freshness) {
        return new SourceFreshness(rows -> {
            var all = new HashMap<UUID, Freshness>();
            rows.forEach(row -> all.put(row.id(), freshness));
            return all;
        });
    }

    /** {@code facts} of the same result on another work item. */
    public static ResultFacts onItem(ResultFacts f, long itemId) {
        return copy(f, itemId, f.practiceVersionId(), f.migratedHistory(), f.sourceKinds());
    }

    /** {@code facts} of the same result recorded before the current result model. */
    public static ResultFacts migrated(ResultFacts f) {
        return copy(f, f.itemId(), f.practiceVersionId(), true, f.sourceKinds());
    }

    /** {@code facts} of the same result, recorded under no practice version. */
    public static ResultFacts withoutPracticeVersion(ResultFacts f) {
        return copy(f, f.itemId(), null, f.migratedHistory(), f.sourceKinds());
    }

    /** {@code facts} as a history read loads a row that recorded no source kinds. */
    public static ResultFacts withoutSourceKinds(ResultFacts f) {
        return withSourceKinds(f, null);
    }

    /** {@code facts} of the same result that consulted {@code sourceKinds}. */
    public static ResultFacts withSourceKinds(ResultFacts f, @Nullable List<String> sourceKinds) {
        return copy(f, f.itemId(), f.practiceVersionId(), f.migratedHistory(), sourceKinds);
    }

    private static ResultFacts copy(
            ResultFacts f,
            long itemId,
            @Nullable Long practiceVersionId,
            boolean migratedHistory,
            @Nullable List<String> sourceKinds) {
        return new ResultFacts(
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

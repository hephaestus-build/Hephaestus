package de.tum.cit.aet.hephaestus.reviews.findings.spi;

import de.tum.cit.aet.hephaestus.context.entities.items.spi.ItemRef;
import de.tum.cit.aet.hephaestus.platform.privacy.spi.PersonCopyIdentity;
import de.tum.cit.aet.hephaestus.reviews.checks.spi.CheckMarkKind;
import de.tum.cit.aet.hephaestus.reviews.checks.spi.CheckOutcome;
import de.tum.cit.aet.hephaestus.reviews.checks.spi.NoLongerHolds;
import de.tum.cit.aet.hephaestus.reviews.checks.spi.RawCheckAccess;
import de.tum.cit.aet.hephaestus.reviews.checks.spi.ReviewOrigin;
import de.tum.cit.aet.hephaestus.reviews.checks.spi.Severity;
import java.time.Instant;
import java.util.List;
import java.util.UUID;
import org.jspecify.annotations.Nullable;
import tools.jackson.databind.JsonNode;

@RawCheckAccess
public record CheckHistoryEntry(
        UUID checkId,
        UUID reviewId,
        long practiceId,
        String practiceSlug,
        @Nullable String practiceName,
        int practiceVersion,
        long itemId,
        String itemKind,
        String revision,
        @Nullable Long aboutAccountId,
        CheckOutcome outcome,
        @Nullable Severity severity,
        @Nullable String summary,
        Instant recordedAt,
        @Nullable NoLongerHolds lapsed,
        @Nullable Instant capturedAt,
        StoredWorkVersion storedWorkVersion,
        List<CheckMarkKind> activeMarks,
        List<ProblemHistoryEntry> problems,
        List<String> openQuestions,
        @Nullable String notRead,
        ItemRef item,
        ReviewOrigin origin,
        @Nullable String explanation,
        @Nullable JsonNode evidence,
        @Nullable JsonNode example,
        @Nullable JsonNode facts,
        @Nullable JsonNode criteria,
        List<UUID> sourceJobIds,
        List<PersonCopyIdentity> copiedIdentities,
        List<Long> repositoryIds,
        boolean copyAuthorityComplete) {
    public CheckHistoryEntry {
        activeMarks = List.copyOf(activeMarks);
        problems = List.copyOf(problems);
        openQuestions = List.copyOf(openQuestions);
        sourceJobIds = List.copyOf(sourceJobIds);
        copiedIdentities = List.copyOf(copiedIdentities);
        repositoryIds = List.copyOf(repositoryIds);
        evidence = evidence == null ? null : evidence.deepCopy();
        example = example == null ? null : example.deepCopy();
        facts = facts == null ? null : facts.deepCopy();
        criteria = criteria == null ? null : criteria.deepCopy();
    }

    /**
     * How the check's recorded item version compares with the version of the work that Hephaestus stores now. Only an
     * issue or a pull request has a comparable version, and only a check whose words may be read is compared.
     */
    public enum StoredWorkVersion {
        SAME,
        DIFFERENT,
        UNKNOWN
    }

    @Override
    public @Nullable JsonNode evidence() {
        return evidence == null ? null : evidence.deepCopy();
    }

    @Override
    public @Nullable JsonNode example() {
        return example == null ? null : example.deepCopy();
    }

    @Override
    public @Nullable JsonNode facts() {
        return facts == null ? null : facts.deepCopy();
    }

    @Override
    public @Nullable JsonNode criteria() {
        return criteria == null ? null : criteria.deepCopy();
    }
}

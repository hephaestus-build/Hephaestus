package de.tum.cit.aet.hephaestus.mentor.practices.spi;

import de.tum.cit.aet.hephaestus.core.privacy.spi.PersonCopyIdentity;
import de.tum.cit.aet.hephaestus.reviews.practices.spi.RawObservationAccess;
import de.tum.cit.aet.hephaestus.workspaces.practices.spi.FeedbackDestination;
import java.time.Instant;
import java.util.List;
import java.util.UUID;
import org.jspecify.annotations.Nullable;
import tools.jackson.databind.JsonNode;

/**
 * One piece of feedback in a history read, as the viewer may see it.
 *
 * @param wordsAllowed whether the viewer may read the piece's words now: its support is complete and readable to them,
 *     and it is not withdrawn or marked incorrect. When it is false, {@code body} is null.
 * @param copiedIdentities the people whose words its results copied, and those in the piece's own copy record
 * @param copiesRecorded whether the piece has its own copy record. Without one, its composition can have read the words
 *     of people whom {@code copiedIdentities} does not name.
 */
public record FeedbackHistoryEntry(
        UUID feedbackId,
        UUID reviewId,
        @Nullable Long itemId,
        long developerAccountId,
        FeedbackDestination destination,
        FeedbackState state,
        @Nullable String body,
        Instant createdAt,
        @Nullable Instant deliveredAt,
        List<UUID> resultIds,
        List<UUID> problemIds,
        List<String> practiceSlugs,
        @Nullable FeedbackResolution resolution,
        @Nullable FeedbackUsefulness usefulness,
        List<UUID> sourceJobIds,
        List<PersonCopyIdentity> copiedIdentities,
        List<Long> repositoryIds,
        @Nullable UUID threadId,
        boolean copyAuthorityComplete,
        @Nullable JsonNode publicHistory,
        boolean wordsAllowed,
        boolean copiesRecorded) {
    public FeedbackHistoryEntry {
        resultIds = List.copyOf(resultIds);
        problemIds = List.copyOf(problemIds);
        practiceSlugs = List.copyOf(practiceSlugs);
        sourceJobIds = List.copyOf(sourceJobIds);
        copiedIdentities = List.copyOf(copiedIdentities);
        repositoryIds = List.copyOf(repositoryIds);
        publicHistory = publicHistory == null ? null : publicHistory.deepCopy();
    }

    @Override
    @RawObservationAccess
    public @Nullable JsonNode publicHistory() {
        return publicHistory == null ? null : publicHistory.deepCopy();
    }
}

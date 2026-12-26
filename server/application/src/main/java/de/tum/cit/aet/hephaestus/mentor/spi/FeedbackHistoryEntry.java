package de.tum.cit.aet.hephaestus.mentor.spi;

import de.tum.cit.aet.hephaestus.accounts.privacy.spi.PersonCopyIdentity;
import de.tum.cit.aet.hephaestus.agentruns.spi.HistoryCustody;
import de.tum.cit.aet.hephaestus.practices.contract.FeedbackDestination;
import de.tum.cit.aet.hephaestus.reviews.spi.FeedbackResolution;
import de.tum.cit.aet.hephaestus.reviews.spi.FeedbackState;
import de.tum.cit.aet.hephaestus.reviews.spi.FeedbackUsefulness;
import de.tum.cit.aet.hephaestus.reviews.spi.RawObservationAccess;
import java.time.Instant;
import java.util.Collection;
import java.util.List;
import java.util.UUID;
import org.jspecify.annotations.Nullable;
import tools.jackson.databind.JsonNode;

/**
 * One piece of feedback in a history read, as the viewer may see it.
 *
 * @param problemIds the problems it is about: each one that its basis names, and every problem of a result that its
 *     basis names without a problem
 * @param wordsAllowed whether the viewer may read the piece's words now: its support is complete and readable to them,
 *     and it is not withdrawn or marked incorrect. When it is false, {@code body} is null.
 * @param copiedIdentities the people whose words its results copied, and those in the piece's own copy record
 * @param copiesRecorded whether the piece has its own copy record. Without one, its composition can have read the words
 *     of people whom {@code copiedIdentities} does not name.
 * @param shownByTurnAt when the turn began whose answer shows {@code body}. Null for a piece that no answer shows, and
 *     for a receipt from 0.x, whose turn is not known.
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
        boolean copiesRecorded,
        @Nullable Instant shownByTurnAt) {
    public FeedbackHistoryEntry {
        resultIds = List.copyOf(resultIds);
        problemIds = List.copyOf(problemIds);
        practiceSlugs = List.copyOf(practiceSlugs);
        sourceJobIds = List.copyOf(sourceJobIds);
        copiedIdentities = List.copyOf(copiedIdentities);
        repositoryIds = List.copyOf(repositoryIds);
        publicHistory = publicHistory == null ? null : publicHistory.deepCopy();
    }

    /** The same piece with no words and none of the people whose words it can hold. */
    public FeedbackHistoryEntry withoutWords() {
        return new FeedbackHistoryEntry(
                feedbackId,
                reviewId,
                itemId,
                developerAccountId,
                destination,
                state,
                null,
                createdAt,
                deliveredAt,
                resultIds,
                problemIds,
                practiceSlugs,
                resolution,
                usefulness,
                List.of(),
                List.of(),
                List.of(),
                threadId,
                copyAuthorityComplete,
                null,
                false,
                copiesRecorded,
                shownByTurnAt);
    }

    @Override
    @RawObservationAccess
    public @Nullable JsonNode publicHistory() {
        return publicHistory == null ? null : publicHistory.deepCopy();
    }

    /** What a copy of this piece's words must record before they cross a runtime boundary. */
    public HistoryCustody custody() {
        return new HistoryCustody(copyAuthorityComplete, false, copiedIdentities, repositoryIds, sourceJobIds);
    }

    /**
     * Everyone whose words these pieces can hold. Null when that is not known: a piece without its own copy record can
     * hold words of people whom its results do not name, and a piece whose results may not be read names nobody.
     */
    public static @Nullable List<PersonCopyIdentity> people(Collection<FeedbackHistoryEntry> entries) {
        if (!entries.stream().allMatch(entry -> entry.copiesRecorded() && entry.copyAuthorityComplete())) return null;
        return entries.stream()
                .flatMap(entry -> entry.copiedIdentities().stream())
                .distinct()
                .toList();
    }
}

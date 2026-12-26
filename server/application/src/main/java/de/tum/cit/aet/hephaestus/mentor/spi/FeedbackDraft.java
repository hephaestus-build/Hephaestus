package de.tum.cit.aet.hephaestus.mentor.spi;

import de.tum.cit.aet.hephaestus.accounts.privacy.spi.PersonCopyIdentity;
import de.tum.cit.aet.hephaestus.delivery.spi.FeedbackCopyInput;
import de.tum.cit.aet.hephaestus.practices.contract.FeedbackDestination;
import de.tum.cit.aet.hephaestus.reviews.spi.FeedbackState;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import org.jspecify.annotations.Nullable;

/**
 * @param model the model that composed the words, as its provider names it, for their provenance record; {@code null}
 *     when it is unknown
 * @param copiedPeople everyone whose words this piece's own composition read beyond the results of its review, which
 *     carry their own copy record; {@code null} when not all of them are known
 */
public record FeedbackDraft(
        UUID id,
        long workspaceId,
        UUID reviewId,
        @Nullable Long itemId,
        long developerId,
        FeedbackDestination destination,
        FeedbackState state,
        @Nullable FeedbackStopReason stopReason,
        @Nullable String body,
        List<FeedbackBasisInput> basis,
        List<FeedbackCopyInput> copies,
        Map<FeedbackCheckStage, FeedbackChecks> checks,
        @Nullable FeedbackCompositionTrace composition,
        @Nullable Page page,
        @Nullable String model,
        @Nullable List<PersonCopyIdentity> copiedPeople,
        @Nullable Edit edit) {
    /** The exact checked correction that the mentor submits instead of a new post. */
    public record Edit(UUID targetId, String draftId) {}

    /**
     * @param occurrences the earlier results of the practice that the composition read, without the ones that the person
     *     had answered; the card shows no other
     */
    public record Page(String title, String body, String nextStep, Set<UUID> occurrences) {
        public Page {
            occurrences = Set.copyOf(occurrences);
        }
    }

    public FeedbackDraft(
            UUID id,
            long workspaceId,
            UUID reviewId,
            @Nullable Long itemId,
            long developerId,
            FeedbackDestination destination,
            FeedbackState state,
            @Nullable FeedbackStopReason stopReason,
            @Nullable String body,
            List<FeedbackBasisInput> basis,
            List<FeedbackCopyInput> copies,
            Map<FeedbackCheckStage, FeedbackChecks> checks,
            @Nullable FeedbackCompositionTrace composition,
            @Nullable Page page) {
        this(
                id,
                workspaceId,
                reviewId,
                itemId,
                developerId,
                destination,
                state,
                stopReason,
                body,
                basis,
                copies,
                checks,
                composition,
                page,
                null,
                null,
                null);
    }

    public FeedbackDraft {
        if (page != null && (destination != FeedbackDestination.PRACTICE_PAGE || body != null))
            throw new IllegalArgumentException(
                    "Structured page feedback needs the practice-page destination and no rendered body.");
        basis = List.copyOf(basis);
        copies = List.copyOf(copies);
        checks = Map.copyOf(checks);
        copiedPeople = copiedPeople == null ? null : List.copyOf(copiedPeople);
    }

    /** This draft, composed from the words of these people; {@code null} when not all of them are known. */
    public FeedbackDraft withCopiedPeople(@Nullable List<PersonCopyIdentity> people) {
        return with(people, edit);
    }

    public FeedbackDraft withEdit(Edit correction) {
        return with(copiedPeople, correction);
    }

    private FeedbackDraft with(@Nullable List<PersonCopyIdentity> people, @Nullable Edit correction) {
        return new FeedbackDraft(
                id,
                workspaceId,
                reviewId,
                itemId,
                developerId,
                destination,
                state,
                stopReason,
                body,
                basis,
                copies,
                checks,
                composition,
                page,
                model,
                people,
                correction);
    }
}

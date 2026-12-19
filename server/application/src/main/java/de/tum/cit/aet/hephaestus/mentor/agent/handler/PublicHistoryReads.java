package de.tum.cit.aet.hephaestus.mentor.agent.handler;

import de.tum.cit.aet.hephaestus.core.privacy.spi.PersonCopyIdentity;
import de.tum.cit.aet.hephaestus.mentor.agent.context.providers.PublicHistoryContentSource;
import de.tum.cit.aet.hephaestus.mentor.agent.handler.composition.FeedbackPackage;
import de.tum.cit.aet.hephaestus.reviews.agent.adapter.EvidenceReceipts;
import de.tum.cit.aet.hephaestus.reviews.agent.context.AttemptCopyReceipts;
import de.tum.cit.aet.hephaestus.reviews.agent.handler.ResultAdmissionService;
import de.tum.cit.aet.hephaestus.reviews.agent.handler.ResultAdmissionService.AdmissionIdentity;
import de.tum.cit.aet.hephaestus.reviews.agent.handler.ResultAdmissionService.PublicHistoryRefusedException;
import de.tum.cit.aet.hephaestus.reviews.agent.job.ReviewJob;
import de.tum.cit.aet.hephaestus.reviews.agent.job.ReviewJobAssignments;
import de.tum.cit.aet.hephaestus.reviews.practices.spi.ReviewKind;
import java.util.List;
import java.util.Objects;
import java.util.function.Supplier;
import lombok.RequiredArgsConstructor;
import org.jspecify.annotations.Nullable;
import org.springframework.transaction.support.TransactionTemplate;

/** Reads the work's public feedback history for one attempt, and names the people whose words that read holds. */
@RequiredArgsConstructor
final class PublicHistoryReads {
    private final ReviewJobAssignments assignments;
    private final AttemptCopyReceipts receipts;
    private final PublicHistoryContentSource history;
    private final TransactionTemplate transactions;

    /** @param owned locks the attempt and gives its job, inside this read's transaction */
    PublicHistoryContentSource.PublicHistoryRead read(AdmissionIdentity identity, Supplier<ReviewJob> owned) {
        return receipts.indexLateRead(
                identity,
                () -> Objects.requireNonNull(transactions.execute(status -> {
                    receipts.holdCopyAdmission();
                    var job = owned.get();
                    if (!ResultAdmissionService.isAdmitted(job)
                            || assignments.review(job).kind() != ReviewKind.ITEM)
                        throw new PublicHistoryRefusedException("History requires an admitted item review");
                    // The owned attempt and the copy admission stay locked while the history is read, so no erasure
                    // falls between reading a copy and indexing it.
                    return history.publicSameItemFeedback(job, assignments.load(job));
                })),
                read -> new AttemptCopyReceipts.LateCopies(read.copies()));
    }

    /**
     * Everyone whose words the review on the work read beyond its own results: those of the public history that it was
     * composed on, read again while that history is unchanged. Null when they are not all known, and for a private
     * package: its composition read the developer's private history, which names no version to compare.
     */
    @Nullable
    List<PersonCopyIdentity> people(AdmissionIdentity identity, FeedbackPackage request, Supplier<ReviewJob> owned) {
        String composedOn = request.publicComposition() ? request.publicationContext() : null;
        if (composedOn == null) return null;
        try {
            var current = read(identity, owned);
            return composedOn.equals(current.response().publicationContext()) ? current.people() : null;
        } catch (PublicHistoryRefusedException | EvidenceReceipts.CopyUnavailableException unreadable) {
            return null;
        }
    }
}

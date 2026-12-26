package de.tum.cit.aet.hephaestus.mentor.feedback;

import de.tum.cit.aet.hephaestus.accounts.privacy.spi.PersonCopyIdentity;
import de.tum.cit.aet.hephaestus.mentor.provenance.ProvenanceRecord;
import de.tum.cit.aet.hephaestus.mentor.provenance.ProvenanceSigner;
import de.tum.cit.aet.hephaestus.mentor.spi.FeedbackDraft;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import de.tum.cit.aet.hephaestus.practices.contract.FeedbackDestination;
import de.tum.cit.aet.hephaestus.reviews.spi.FeedbackState;
import de.tum.cit.aet.hephaestus.work.contract.ItemOrigins;
import java.time.Instant;
import java.util.Collection;
import java.util.List;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import org.jspecify.annotations.Nullable;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

/**
 * Records new prepared feedback in the ledger, inside the preparing transaction: it signs the words that the
 * preparation fixes, writes the feedback, its result basis, its copies and its copy record, and counts the state that
 * the feedback starts in.
 */
@Component
@ConditionalOnServerRole
@RequiredArgsConstructor
public class FeedbackLedgerRecorder {
    private final FeedbackRepository feedback;
    private final FeedbackBasisRepository basis;
    private final FeedbackCopyRepository copies;
    private final ProvenanceSigner provenance;
    private final FeedbackOutcomes outcomes;
    private final FeedbackCopiedIdentities copiedIdentities;
    private final ReviewFeedbackRecords records;
    private final ItemOrigins origins;

    /** Read once before the composer locks the results. A practice page has no item. */
    @Transactional(propagation = Propagation.MANDATORY)
    public ItemOrigins.@Nullable Origin originForPackage(long workspaceId, long itemId, List<FeedbackDraft> drafts) {
        return drafts.stream().anyMatch(draft -> draft.destination() != FeedbackDestination.PRACTICE_PAGE)
                ? origins.origin(workspaceId, itemId)
                : null;
    }

    /**
     * The people to record for a new piece, as {@link FeedbackCopiedIdentities#of} gives them. Call it before the
     * transaction holds a person's identity.
     */
    public FeedbackCopiedIdentities.CopiedPeople copiedPeople(
            long workspaceId,
            UUID reviewId,
            @Nullable List<PersonCopyIdentity> copiedPeople,
            Collection<UUID> resultIds) {
        return copiedIdentities.of(workspaceId, reviewId, copiedPeople, resultIds);
    }

    /** @param copied as {@link #copiedPeople} gives them for this piece */
    @Transactional(propagation = Propagation.MANDATORY)
    public void record(
            Feedback row,
            List<FeedbackBasis> edges,
            List<FeedbackCopy> planned,
            @Nullable String model,
            FeedbackCopiedIdentities.CopiedPeople copied,
            Instant preparedAt) {
        sign(row, planned, model, preparedAt);
        feedback.saveAndFlush(row);
        basis.saveAll(edges);
        copies.saveAll(planned);
        basis.flush();
        copies.flush();
        copiedIdentities.record(row, copied);
        outcomes.created(row);
    }

    /** Records for each audience of the review that these drafts are stored, each in the state that its row has now. */
    @Transactional(propagation = Propagation.MANDATORY)
    public void recordForReview(long workspaceId, UUID reviewId, List<FeedbackDraft> drafts) {
        boolean forTheWork = drafts.stream()
                .filter(draft -> draft.destination() == FeedbackDestination.ON_WORK)
                .anyMatch(draft -> feedback.findByIdAndWorkspaceId(draft.id(), workspaceId)
                        .filter(row -> row.getState() != FeedbackState.WITHHELD)
                        .isPresent());
        records.stored(workspaceId, reviewId, drafts, forTheWork);
    }

    /**
     * Signs the words that this preparation fixes: the feedback's body and each note's own words. They do not change
     * afterwards, so each record holds for every copy that carries them.
     */
    private void sign(Feedback row, List<FeedbackCopy> planned, @Nullable String model, Instant preparedAt) {
        String body = row.getBody();
        if (body != null)
            row.setProvenance(provenance
                    .sign(ProvenanceRecord.Kind.FEEDBACK, body, model, preparedAt)
                    .jws());
        for (var copy : planned) {
            String words = copy.getBody();
            if (words != null)
                copy.setProvenance(provenance
                        .sign(ProvenanceRecord.Kind.FEEDBACK, words, model, preparedAt)
                        .jws());
        }
    }
}

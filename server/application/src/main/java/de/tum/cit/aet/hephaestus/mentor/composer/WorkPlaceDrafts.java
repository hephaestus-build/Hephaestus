package de.tum.cit.aet.hephaestus.mentor.composer;

import de.tum.cit.aet.hephaestus.accounts.privacy.spi.PersonCopyIdentity;
import de.tum.cit.aet.hephaestus.agentruns.context.HistoryCopy;
import de.tum.cit.aet.hephaestus.delivery.spi.FeedbackAnchor;
import de.tum.cit.aet.hephaestus.mentor.feedback.text.ComposedFeedback;
import de.tum.cit.aet.hephaestus.mentor.handler.FeedbackCompositionService;
import de.tum.cit.aet.hephaestus.mentor.handler.FeedbackDraftBuilder;
import de.tum.cit.aet.hephaestus.mentor.handler.composition.FeedbackPackage;
import de.tum.cit.aet.hephaestus.mentor.spi.FeedbackDraft;
import de.tum.cit.aet.hephaestus.mentor.spi.FeedbackHistoryQuery;
import de.tum.cit.aet.hephaestus.mentor.spi.FeedbackRepair;
import de.tum.cit.aet.hephaestus.mentor.spi.FeedbackStopReason;
import de.tum.cit.aet.hephaestus.mentor.spi.WorkPlaceCompositions.Check;
import de.tum.cit.aet.hephaestus.mentor.spi.WorkPlaceCompositions.CheckRefusal;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import de.tum.cit.aet.hephaestus.reviews.handler.AdmissionConflictException;
import de.tum.cit.aet.hephaestus.reviews.job.ReviewJob;
import de.tum.cit.aet.hephaestus.reviews.spi.AdmittedResultSnapshot;
import de.tum.cit.aet.hephaestus.reviews.spi.FeedbackState;
import de.tum.cit.aet.hephaestus.workspaces.spi.FeedbackDestination;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import org.jspecify.annotations.Nullable;
import org.springframework.stereotype.Component;
import org.springframework.web.server.ResponseStatusException;

/** Builds the work call's drafts and checks whether they can be posted or edited. Only the commit can submit them. */
@Component
@ConditionalOnServerRole
@RequiredArgsConstructor
class WorkPlaceDrafts {
    private final FeedbackCompositionService composition;
    private final FeedbackHistoryQuery publication;
    private final FeedbackRepair repairs;

    Built build(
            ReviewJob job,
            FeedbackPackage request,
            List<AdmittedResultSnapshot> rows,
            Set<UUID> publicResults,
            Map<ComposedFeedback.Anchor, FeedbackAnchor> anchors,
            @Nullable List<PersonCopyIdentity> historyPeople) {
        var read = composition.readForPreparation(job, rows);
        var built = FeedbackDraftBuilder.build(job, request, rows, publicResults, read.support(), anchors);
        // Only the handoff and the public history were available to the composer.
        var drafts = built.stream()
                .map(draft -> draft.withCopiedPeople(historyPeople))
                .toList();
        return new Built(drafts, read.copies());
    }

    /** A public piece composed from a history that changed since the prompt read it cannot be prepared. */
    List<FeedbackStopReason> refusals(ReviewJob job, List<FeedbackDraft> drafts, @Nullable String publicationContext) {
        var refused = new ArrayList<FeedbackStopReason>();
        for (var draft : drafts) {
            Long itemId = draft.itemId();
            if (draft.destination() != FeedbackDestination.ON_WORK
                    || draft.state() == FeedbackState.WITHHELD
                    || draft.copies().isEmpty()
                    || itemId == null) continue;
            publication
                    .publicationRefusal(
                            job.getWorkspaceId(), itemId, job.getReviewId(), draft.developerId(), publicationContext)
                    .ifPresent(refused::add);
        }
        return refused;
    }

    /** Bind edit_own to the same checked package as the legacy tool, independent of JSON layout and read time. */
    Check checkEdit(FeedbackPackage request, List<FeedbackDraft> drafts, UUID target) {
        if (drafts.size() != 1) throw new AdmissionConflictException();
        var proposal = drafts.getFirst();
        var correction = new FeedbackPackage(
                request.basisResultIds(), request.composition(), true, request.publicationContext(), target);
        String draftId = correction.draftId(proposal.reviewId());
        var draft = proposal.withEdit(new FeedbackDraft.Edit(target, draftId));
        try {
            // Check the recorded readback now. The commit repeats the check under the target lock.
            repairs.check(draft, target, draftId);
        } catch (IllegalArgumentException | ResponseStatusException refused) {
            return new Check.Refused(CheckRefusal.DRAFT_INVALID, List.of("This copy cannot be edited."));
        }
        return new Check.Checked(draftId, List.of(draft));
    }

    record Built(List<FeedbackDraft> drafts, List<HistoryCopy> copies) {}
}

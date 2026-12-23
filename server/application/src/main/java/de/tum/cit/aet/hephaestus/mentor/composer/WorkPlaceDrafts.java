package de.tum.cit.aet.hephaestus.mentor.composer;

import de.tum.cit.aet.hephaestus.accounts.privacy.spi.PersonCopyIdentity;
import de.tum.cit.aet.hephaestus.delivery.spi.FeedbackAnchor;
import de.tum.cit.aet.hephaestus.mentor.feedback.text.ComposedFeedback;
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
    private final FeedbackHistoryQuery publication;
    private final FeedbackRepair repairs;

    /** Only the handoff and the public history were available to the composer, so nothing private is read here. */
    List<FeedbackDraft> build(
            ReviewJob job,
            FeedbackPackage request,
            List<AdmittedResultSnapshot> rows,
            Set<UUID> publicResults,
            Map<ComposedFeedback.Anchor, FeedbackAnchor> anchors,
            @Nullable List<PersonCopyIdentity> historyPeople) {
        return FeedbackDraftBuilder.build(job, request, rows, publicResults, List.of(), anchors).stream()
                .map(draft -> draft.withCopiedPeople(historyPeople))
                .toList();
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

    /**
     * Whether the summary of the drafts repeats the last one on this work. Preparation withholds such a review with
     * all of its new line notes.
     */
    boolean repeatsLastSummary(ReviewJob job, List<FeedbackDraft> drafts) {
        return drafts.stream()
                .filter(draft ->
                        draft.destination() == FeedbackDestination.ON_WORK && draft.state() != FeedbackState.WITHHELD)
                .anyMatch(draft -> {
                    String summary = draft.body();
                    Long itemId = draft.itemId();
                    return summary != null
                            && itemId != null
                            && !ComposedFeedback.NOTES_REPLY.equals(summary)
                            && publication.repeatsLastSummary(
                                    job.getWorkspaceId(), itemId, draft.developerId(), summary);
                });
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
            return new Check.Refused(CheckRefusal.DRAFT_INVALID, List.of("This copy cannot be edited."), false);
        }
        return new Check.Checked(draftId, List.of(draft));
    }
}

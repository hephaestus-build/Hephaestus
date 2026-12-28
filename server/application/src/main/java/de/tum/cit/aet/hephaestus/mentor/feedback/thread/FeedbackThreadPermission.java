package de.tum.cit.aet.hephaestus.mentor.feedback.thread;

import de.tum.cit.aet.hephaestus.mentor.feedback.Feedback;
import de.tum.cit.aet.hephaestus.mentor.feedback.FeedbackBasisRepository;
import de.tum.cit.aet.hephaestus.mentor.feedback.FeedbackCopy;
import de.tum.cit.aet.hephaestus.mentor.feedback.FeedbackVisibilityService;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import de.tum.cit.aet.hephaestus.reviews.model.ResultFacts;
import de.tum.cit.aet.hephaestus.reviews.result.ThreadEvidence;
import de.tum.cit.aet.hephaestus.reviews.spi.EvidenceAuthorization;
import de.tum.cit.aet.hephaestus.work.evidence.SourceUsePurpose;
import java.util.HashMap;
import java.util.List;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import org.jspecify.annotations.Nullable;
import org.springframework.stereotype.Component;

/** Decides whether the current note and its evidence still permit a thread change. */
@Component
@ConditionalOnServerRole
@RequiredArgsConstructor
class FeedbackThreadPermission {
    private final FeedbackThreadResolutionRepository resolutions;
    private final ThreadEvidence results;
    private final FeedbackVisibilityService visibility;
    private final FeedbackBasisRepository basis;
    private final EvidenceAuthorization authorization;
    private final FeedbackThreadEvidence evidence;

    @Nullable
    FeedbackThreadStopReason refusal(
            FeedbackThreadResolution row, Feedback owner, FeedbackCopy copy, boolean requireGone) {
        long workspaceId = row.getWorkspaceId();
        if (resolutions.humanControlled(workspaceId, row.getItemId(), row.getThreadRef()))
            return FeedbackThreadStopReason.HUMAN_CONTROLLED;
        // A note whose own evidence a person marked incorrect is being retracted: its thread is no longer the claim.
        if ("GONE".equals(copy.getWanted())
                || copy.getRemovalAskedAt() != null
                || visibility.withdrawn(workspaceId, copy.getFeedbackId())
                || basis.isIncorrect(workspaceId, copy.getFeedbackId())) return FeedbackThreadStopReason.WITHDRAWN;
        var standing = evidence.standing(
                workspaceId, evidence.cited(workspaceId, owner.getReviewId(), owner.getId(), copy.getPosition()));
        if (requireGone && standing.verdict() != FeedbackThreadEvidence.Verdict.GONE)
            return FeedbackThreadStopReason.WITHDRAWN;
        return permitted(workspaceId, owner, standing) ? null : FeedbackThreadStopReason.NOT_PERMITTED;
    }

    /** The note's basis and the results that decided whether the problems are gone or back. */
    private boolean permitted(long workspaceId, Feedback owner, FeedbackThreadEvidence.Standing standing) {
        var support = new HashMap<UUID, ResultFacts>();
        results.basis(workspaceId, owner.getId()).forEach(result -> support.put(result.id(), result));
        // A deciding result replaces the same result of the basis.
        results.deciding(workspaceId, standing.deciding()).forEach(result -> support.put(result.id(), result));
        return !support.isEmpty()
                && authorization
                                .permitsAll(
                                        workspaceId,
                                        List.copyOf(support.values()),
                                        SourceUsePurpose.PRACTICE_FEEDBACK_DELIVERY)
                                .size()
                        == support.size();
    }
}

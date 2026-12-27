package de.tum.cit.aet.hephaestus.mentor.runtime;

import de.tum.cit.aet.hephaestus.mentor.runtime.MentorEvent.Reason;
import de.tum.cit.aet.hephaestus.mentor.spi.ReviewScope;
import de.tum.cit.aet.hephaestus.mentor.spi.ReviewSeals;
import de.tum.cit.aet.hephaestus.mentor.spi.SealedReviewRef;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import de.tum.cit.aet.hephaestus.reviews.spi.FeedbackProducer;
import de.tum.cit.aet.hephaestus.reviews.spi.TeamAiReviewCheck;
import de.tum.cit.aet.hephaestus.workspaces.project.spi.ProjectTeams;
import de.tum.cit.aet.hephaestus.workspaces.spi.WorkspaceQueries;
import java.util.Optional;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

/** The team must still own the submitted work, and the workspace must still allow the call. */
@Component
@ConditionalOnServerRole
@RequiredArgsConstructor
class ReviewAuthority {
    private final ReviewSeals seals;
    private final ProjectTeams teams;
    private final WorkspaceQueries workspaces;
    private final TeamAiReviewCheck teamAi;

    /**
     * Why a team's sealed event may open no request, or empty when it may. The team's settings are left to the claim,
     * which asks them once the review has ended: one that is off only between the seal and that end then loses nothing.
     * MANDATORY.
     */
    @Transactional(propagation = Propagation.MANDATORY)
    public Optional<Reason> openRefusal(ReviewScope.Team team, SealedReviewRef review) {
        var gone = standing(team, review);
        if (gone.isPresent()) return gone;
        return seals.sealedFor(review, FeedbackProducer.TEAM) ? Optional.empty() : Optional.of(Reason.EVENT_MISMATCH);
    }

    /** Holds the team's row: why the team is not there to have the review, or empty when it is. */
    private Optional<Reason> standing(ReviewScope.Team team, SealedReviewRef review) {
        if (review.workspaceId() != team.workspaceId()) return Optional.of(Reason.EVENT_MISMATCH);
        return teams.hold(team.workspaceId(), team.teamId())
                        .filter(ProjectTeams.Hold.STANDING::equals)
                        .isEmpty()
                ? Optional.of(Reason.TEAM_GONE)
                : Optional.empty();
    }

    @Transactional(propagation = Propagation.MANDATORY)
    public Optional<Reason> refusal(ReviewScope scope, SealedReviewRef review) {
        if (!(scope instanceof ReviewScope.Team team)) return Optional.of(Reason.EVENT_MISMATCH);
        long workspace = team.workspaceId();
        var gone = standing(team, review);
        if (gone.isPresent()) return gone;
        // The team AI rule first: where it follows the team mentor setting, both refusals end the request the same way
        // as the claim's.
        if (!teamAi.permits(workspace, review.reviewId())) return Optional.of(Reason.TEAM_NOT_ADMITTED);
        boolean teamMentor = workspaces
                .findById(workspace)
                .map(found -> found.features().teamMentorEnabled())
                .orElse(false);
        if (!teamMentor) return Optional.of(Reason.FEATURE_OFF);
        if (!seals.sealedFor(review, FeedbackProducer.TEAM)) return Optional.of(Reason.EVENT_MISMATCH);
        return Optional.empty();
    }
}

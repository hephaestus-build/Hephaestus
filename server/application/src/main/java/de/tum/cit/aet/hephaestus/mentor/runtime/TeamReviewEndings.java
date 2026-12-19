package de.tum.cit.aet.hephaestus.mentor.runtime;

import de.tum.cit.aet.hephaestus.core.runtime.ConditionalOnServerRole;
import de.tum.cit.aet.hephaestus.mentor.conversation.spi.TeamMessageKind;
import de.tum.cit.aet.hephaestus.mentor.conversation.spi.TeamPlacePosts;
import de.tum.cit.aet.hephaestus.mentor.conversation.spi.TeamPost;
import de.tum.cit.aet.hephaestus.mentor.conversation.spi.TeamPostResult;
import de.tum.cit.aet.hephaestus.mentor.spi.ReviewScope;
import de.tum.cit.aet.hephaestus.reviews.practices.spi.TeamFeedbackPort;
import de.tum.cit.aet.hephaestus.workspaces.project.spi.ProjectTeams;
import java.io.Serial;
import java.util.List;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import org.jspecify.annotations.Nullable;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

/**
 * Records how a team review ended without the mentor's feedback (ADR 0165): the team feedback {@code WITHHELD} with its
 * code, and the fixed line in the review's discussion, in the caller's transaction. The team sees only the line; the
 * code stays on the record.
 */
@Component
@ConditionalOnServerRole
@RequiredArgsConstructor
class TeamReviewEndings {
    private final ProjectTeams teams;
    private final TeamFeedbackPort feedback;
    private final TeamPlacePosts posts;
    private final ExhaustedClaims exhausted;

    /** {@link ExhaustedClaims#reason}, for a team's review or question. */
    MentorRequest.EndReason reason(
            MentorRequest.EndReason rule, long workspace, @Nullable UUID attempt, @Nullable Long epoch) {
        return exhausted.reason(rule, workspace, attempt, epoch);
    }

    /** {@link ExhaustedClaims#ended}, for a team's review or question. */
    void ended(ReviewScope.Team team, MentorRequest.EndReason reason) {
        exhausted.ended(team, reason);
    }

    /**
     * For a path that skips held rows: it waits at most 200 ms at the post. The caller holds the review's key lock and
     * the request. The order is the team, the record, then the thread, which is the last lock.
     *
     * @throws Busy while another transaction holds the team or the thread; the caller's transaction must roll back
     */
    @Transactional(propagation = Propagation.MANDATORY)
    public void withheldWithoutWaiting(ReviewScope.Team team, UUID review, UUID request, Enum<?> reason) {
        if (teams.tryHold(team.workspaceId(), team.teamId()).isEmpty()) throw new Busy();
        feedback.withheld(team.workspaceId(), review, reason);
        switch (posts.tryPost(line(team, review, request))) {
            case TeamPostResult.Written _ -> {}
            case TeamPostResult.AlreadyPosted _ -> {}
            case TeamPostResult.Busy _ -> throw new Busy();
            case TeamPostResult.Conflict _ ->
                throw new IllegalStateException("The discussion of review " + review + " holds other feedback");
        }
    }

    /**
     * For a path that waits, such as a prepare or a commit: as {@link #withheldWithoutWaiting}, but it waits at each
     * lock. The caller already holds the workspace row, the team's members and the request.
     */
    @Transactional(propagation = Propagation.MANDATORY)
    public void withheld(ReviewScope.Team team, UUID review, UUID request, Enum<?> reason) {
        if (teams.hold(team.workspaceId(), team.teamId()).isEmpty())
            throw new IllegalStateException("The team of review " + review + " is unknown");
        feedback.withheld(team.workspaceId(), review, reason);
        switch (posts.post(line(team, review, request))) {
            case TeamPostResult.Written _ -> {}
            case TeamPostResult.AlreadyPosted _ -> {}
            case TeamPostResult.Busy _ -> throw new IllegalStateException("A waiting post reported a held row");
            case TeamPostResult.Conflict _ ->
                throw new IllegalStateException("The discussion of review " + review + " holds other feedback");
        }
    }

    private static TeamPost line(ReviewScope.Team team, UUID review, UUID request) {
        return new TeamPost(
                team.workspaceId(),
                team.teamId(),
                review,
                request,
                TeamMessageKind.REVIEW_FEEDBACK,
                new TeamPost.NotComposed(),
                List.of());
    }

    /** Another transaction holds a row that the ending needs. The next pass ends the review again. */
    static final class Busy extends RuntimeException {
        @Serial
        private static final long serialVersionUID = 1L;

        Busy() {
            super("A team review's ending waits for a row that another transaction holds", null, false, false);
        }
    }
}

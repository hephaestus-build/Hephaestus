package de.tum.cit.aet.hephaestus.mentor.runtime;

import de.tum.cit.aet.hephaestus.mentor.runtime.MentorAttempt.WorkClass;
import de.tum.cit.aet.hephaestus.mentor.spi.ReviewScope;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnAgentRuntime;
import java.util.List;
import lombok.RequiredArgsConstructor;
import org.jspecify.annotations.Nullable;
import org.springframework.stereotype.Component;

/**
 * A project team's mentor work in one slot of {@link MentorReviewRunner}: at most one member's question through
 * {@link TeamQuestionWork}, then at most one review attempt through {@link TeamReviewWork}. The question goes first,
 * because a member waits for its answer. The team's claim allows the two leases side by side.
 */
@Component
@ConditionalOnAgentRuntime
@RequiredArgsConstructor
class TeamMentorWork {
    private final MentorTeamAttempts attempts;
    private final TeamReviewWork reviews;
    private final TeamQuestionWork questions;

    /** The project teams after {@code after} with mentor work ({@link MentorTeamAttempts#teams}). */
    List<ReviewScope.Team> teams(ReviewScope.@Nullable Team after, int limit) {
        return attempts.teams(after, limit);
    }

    /** Runs the team's next question, then its next review attempt, each if one is due. */
    void runNext(ReviewScope.Team team) {
        for (var lease : attempts.claim(team, WorkClass.INTERACTIVE, 1, MentorReviewRunner.LEASE)) {
            var _ = questions.run(lease);
        }
        for (var lease : attempts.claim(team, WorkClass.BACKGROUND, 1, MentorReviewRunner.LEASE)) {
            var _ = reviews.run(lease);
        }
    }
}

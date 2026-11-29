package de.tum.cit.aet.hephaestus.conversation;

import de.tum.cit.aet.hephaestus.conversation.spi.TeamPlacePosts;
import de.tum.cit.aet.hephaestus.core.runtime.ConditionalOnServerRole;
import de.tum.cit.aet.hephaestus.practices.spi.ReviewSealed;
import de.tum.cit.aet.hephaestus.practices.spi.ReviewSnapshotQuery;
import de.tum.cit.aet.hephaestus.project.spi.ProjectTeams;
import lombok.RequiredArgsConstructor;
import org.springframework.context.event.EventListener;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

/**
 * Opens the discussion of a team review in the seal's own transaction, so that a member can ask about the review before
 * Hephaestus posts into it. It holds only the team's key, which the thread's row takes anyway: it waits for no removal
 * of the team and no change of its members. A removed team gets the thread too. A team that is gone gets none, and the
 * seal goes on.
 */
@Component
@ConditionalOnServerRole
@RequiredArgsConstructor
class TeamThreadAtSeal {

    private final ReviewSnapshotQuery reviews;
    private final ProjectTeams teams;
    private final TeamPlacePosts posts;

    @EventListener
    @Transactional(propagation = Propagation.MANDATORY)
    public void on(ReviewSealed sealed) {
        reviews.audienceTeamId(sealed.workspaceId(), sealed.reviewId())
                .filter(team -> teams.holdKey(sealed.workspaceId(), team))
                .ifPresent(team -> posts.open(sealed.workspaceId(), team, sealed.reviewId()));
    }
}

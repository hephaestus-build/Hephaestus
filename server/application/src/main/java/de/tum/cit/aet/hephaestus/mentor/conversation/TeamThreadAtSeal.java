package de.tum.cit.aet.hephaestus.mentor.conversation;

import de.tum.cit.aet.hephaestus.core.runtime.ConditionalOnServerRole;
import de.tum.cit.aet.hephaestus.mentor.conversation.spi.TeamPlacePosts;
import de.tum.cit.aet.hephaestus.reviews.practices.spi.ReviewSealed;
import de.tum.cit.aet.hephaestus.reviews.practices.spi.ReviewSnapshotQuery;
import de.tum.cit.aet.hephaestus.workspaces.project.spi.ProjectTeams;
import lombok.RequiredArgsConstructor;
import org.springframework.context.event.EventListener;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

/**
 * Opens the discussion of a team review in the seal's own transaction, so that a member can ask about the review before
 * Hephaestus posts into it. It holds only the team's key, which the thread's row takes anyway, and never waits for it:
 * a removal does not conflict, and a team that another transaction deletes gets no thread. The seal holds rows that a
 * delete of a team takes after the team, so waiting there could cost the seal.
 *
 * <p>A seal publishes {@link ReviewSealed} only while the submitted version stands. A review that seals after its
 * version ended, as after its team was removed, gets its discussion with the first post.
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
                .filter(team -> teams.tryHoldKey(sealed.workspaceId(), team))
                .ifPresent(team -> posts.open(sealed.workspaceId(), team, sealed.reviewId()));
    }
}

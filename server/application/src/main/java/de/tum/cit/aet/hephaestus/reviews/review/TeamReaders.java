package de.tum.cit.aet.hephaestus.reviews.review;

import de.tum.cit.aet.hephaestus.accounts.access.SecurityUtils;
import de.tum.cit.aet.hephaestus.platform.errors.EntityNotFoundException;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import de.tum.cit.aet.hephaestus.reviews.review.model.Review;
import de.tum.cit.aet.hephaestus.workspaces.spi.ContentAudienceGuard;
import de.tum.cit.aet.hephaestus.workspaces.spi.ReviewAudience;
import java.util.Collection;
import java.util.Set;
import java.util.UUID;
import java.util.stream.Collectors;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;

/**
 * The teams whose reviews the signed-in reader may read (ADR 0167 decision 3), as the content audience guard answers
 * for that reader. A read asks once and passes the set to each query, where {@link TeamAudience#RESULT_READABLE} and
 * {@link TeamAudience#FEEDBACK_READABLE} admit those teams. A read without a signed-in account reads no team.
 * The readable fragments also exclude reviews whose submitted version ended.
 */
@Component
@ConditionalOnServerRole
@RequiredArgsConstructor
public class TeamReaders {
    private final ContentAudienceGuard audience;

    /** The teams that the signed-in reader may read in the workspace: none without a reader. */
    public Set<UUID> readableTeams(long workspaceId) {
        return SecurityUtils.getCurrentAccountId()
                .map(reader -> audience.readableTeams(workspaceId, reader))
                .orElse(Set.of());
    }

    /**
     * Whether a reader of {@code teams} reads the review's content: any review but a team's or a private one, and one
     * of those teams.
     */
    public static boolean readable(Review review, Set<UUID> teams) {
        if (PrivateReviews.is(review)) return false;
        return review.getAudience() != ReviewAudience.TEAM || teams.contains(review.getAudienceTeamId());
    }

    /** Whether the reader of {@code content} reads the review: one of its teams, and not of an ended version. */
    public static boolean shows(TeamContent content, Review review) {
        return content.admits(review) && !content.ended(review);
    }

    /** A review outside the reader's teams reads as unknown; a review of an ended version reads as gone. */
    public static void require(TeamContent content, Review review) {
        if (!content.admits(review))
            throw new EntityNotFoundException("Review", review.getId().toString());
        if (content.ended(review)) throw TeamContent.unavailable();
    }

    /**
     * The value of the {@code :readableTeams} and {@code :endedReviews} parameters: a {@code uuid[]} literal,
     * {@code {}} for no team or no ended review.
     */
    public static String parameter(Collection<UUID> teams) {
        return teams.stream().map(UUID::toString).sorted().collect(Collectors.joining(",", "{", "}"));
    }
}

package de.tum.cit.aet.hephaestus.reviews.practices.review;

import de.tum.cit.aet.hephaestus.core.runtime.ConditionalOnServerRole;
import de.tum.cit.aet.hephaestus.core.security.SecurityUtils;
import de.tum.cit.aet.hephaestus.reviews.practices.review.model.Review;
import de.tum.cit.aet.hephaestus.workspaces.integration.core.spi.ContentAudienceGuard;
import de.tum.cit.aet.hephaestus.workspaces.practices.spi.ReviewAudience;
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

    /** Whether a reader of {@code teams} reads the review's content: any review but a team's, and one of those teams. */
    public static boolean readable(Review review, Set<UUID> teams) {
        return review.getAudience() != ReviewAudience.TEAM || teams.contains(review.getAudienceTeamId());
    }

    /**
     * The value of the {@code :readableTeams} and {@code :endedReviews} parameters: a {@code uuid[]} literal,
     * {@code {}} for no team or no ended review.
     */
    public static String parameter(Collection<UUID> teams) {
        return teams.stream().map(UUID::toString).sorted().collect(Collectors.joining(",", "{", "}"));
    }
}

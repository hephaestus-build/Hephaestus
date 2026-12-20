package de.tum.cit.aet.hephaestus.integration.scm.domain.pullrequestreview;

import de.tum.cit.aet.hephaestus.connections.integration.core.spi.IdentityProviderLookup;
import de.tum.cit.aet.hephaestus.core.runtime.ConditionalOnServerRole;
import de.tum.cit.aet.hephaestus.integration.core.connection.IdentityProviderType;
import java.util.Collection;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;

/**
 * The GitLab reviews of erased reviewers: rows without an author on a GitLab provider. Nothing can say whose review
 * such a row was or whether it still stands, so no reader counts it as anyone's review or work (#6209). A GitHub review
 * without an author keeps its place: GitHub issued its ID.
 */
@Component
@ConditionalOnServerRole
@RequiredArgsConstructor
public class ErasedGitLabReviews {
    private static final int BATCH = 1000;

    private final PullRequestReviewRepository reviews;
    private final IdentityProviderLookup providers;

    /** Which of {@code reviewIds} are erased reviewers' GitLab reviews. */
    public Set<Long> among(Collection<Long> reviewIds) {
        if (reviewIds.isEmpty()) return Set.of();
        var gitLab = providers.findByType(IdentityProviderType.GITLAB).stream()
                .map(IdentityProviderLookup.Provider::id)
                .toList();
        if (gitLab.isEmpty()) return Set.of();
        var ids = List.copyOf(reviewIds);
        Set<Long> erased = new HashSet<>();
        for (int from = 0; from < ids.size(); from += BATCH)
            erased.addAll(reviews.findAuthorlessIds(ids.subList(from, Math.min(ids.size(), from + BATCH)), gitLab));
        return erased;
    }

    /** {@code loaded} without the erased reviewers' GitLab reviews, in its order. */
    public List<PullRequestReview> without(List<PullRequestReview> loaded) {
        var authorless = loaded.stream()
                .filter(review -> review.getAuthor() == null)
                .map(PullRequestReview::getId)
                .toList();
        var erased = among(authorless);
        return erased.isEmpty()
                ? loaded
                : loaded.stream()
                        .filter(review -> !erased.contains(review.getId()))
                        .toList();
    }
}

package de.tum.cit.aet.hephaestus.context.queries.activity.overview.dto;

import de.tum.cit.aet.hephaestus.context.entities.items.scm.domain.pullrequest.MergeStateStatus;
import de.tum.cit.aet.hephaestus.context.entities.items.scm.domain.user.UserInfoDTO;
import java.time.Instant;
import org.jspecify.annotations.Nullable;

/**
 * What GitHub says about merging a pull request. Each null value is not known.
 *
 * @param mergeable GitHub's {@code mergeable}: false when the branches conflict
 * @param mergeStateStatus GitHub's {@code mergeStateStatus}
 */
public record GitHubMergeDTO(
        @Nullable Instant mergedAt,
        @Nullable UserInfoDTO mergedBy,
        @Nullable String mergeCommitSha,
        @Nullable String mergeCommitUrl,
        @Nullable Boolean mergeable,
        @Nullable MergeStateStatus mergeStateStatus) {}

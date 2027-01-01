package de.tum.cit.aet.hephaestus.context.queries.activity.overview.dto;

import de.tum.cit.aet.hephaestus.context.entities.items.scm.domain.user.UserInfoDTO;
import java.time.Instant;
import org.jspecify.annotations.Nullable;

/** What GitLab says about the merge of a merge request. Each null value is not known. */
public record GitLabMergeDTO(
        @Nullable Instant mergedAt,
        @Nullable UserInfoDTO mergeUser,
        @Nullable String mergeCommitSha,
        @Nullable String mergeCommitUrl) {}

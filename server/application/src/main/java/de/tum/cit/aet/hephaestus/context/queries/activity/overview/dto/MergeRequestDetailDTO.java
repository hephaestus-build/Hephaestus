package de.tum.cit.aet.hephaestus.context.queries.activity.overview.dto;

import de.tum.cit.aet.hephaestus.context.entities.items.scm.domain.label.LabelInfoDTO;
import de.tum.cit.aet.hephaestus.context.entities.items.scm.domain.user.UserInfoDTO;
import de.tum.cit.aet.hephaestus.context.entities.items.spi.WorkChangesDTO;
import de.tum.cit.aet.hephaestus.context.entities.items.spi.WorkCheckRunsDTO;
import de.tum.cit.aet.hephaestus.context.entities.items.spi.WorkDiscussionsDTO;
import de.tum.cit.aet.hephaestus.context.entities.items.spi.WorkMilestoneDTO;
import de.tum.cit.aet.hephaestus.context.entities.items.spi.WorkTestReportDTO;
import io.swagger.v3.oas.annotations.media.Schema;
import java.time.Instant;
import java.util.List;
import org.jspecify.annotations.NonNull;
import org.jspecify.annotations.Nullable;

/**
 * @param commits null on an issue
 * @param closedBy who closed work that is closed now; null when the tool named nobody
 * @param merge null on an issue
 */
@Schema(name = "GitLabDetail")
public record MergeRequestDetailDTO(
        @NonNull WorkItemDTO work,
        @Nullable String body,
        @NonNull List<LabelInfoDTO> labels,
        @Nullable String sourceBranch,
        @Nullable String targetBranch,
        @Nullable String pipelineStatus,
        @Nullable WorkCheckRunsDTO checkRuns,
        @Nullable Integer changedFiles,
        @Nullable Integer additions,
        @Nullable Integer deletions,
        @Nullable String headSha,
        @Nullable String commitUrl,
        @Nullable String pipelineUrl,
        @Nullable WorkTestReportDTO testReport,
        @NonNull WorkDiscussionsDTO discussions,
        @Nullable WorkChangesDTO changes,
        @Nullable WorkCommitsDTO commits,
        @Nullable List<UserInfoDTO> assignees,
        @Nullable Instant closedAt,
        @Nullable UserInfoDTO closedBy,
        @Nullable GitLabMergeDTO merge,
        @Nullable WorkMilestoneDTO milestone) {}

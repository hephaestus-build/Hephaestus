package de.tum.cit.aet.hephaestus.work.activity.overview.dto;

import de.tum.cit.aet.hephaestus.work.scm.domain.label.LabelInfoDTO;
import de.tum.cit.aet.hephaestus.work.spi.WorkChangesDTO;
import de.tum.cit.aet.hephaestus.work.spi.WorkCheckRunsDTO;
import de.tum.cit.aet.hephaestus.work.spi.WorkDiscussionsDTO;
import de.tum.cit.aet.hephaestus.work.spi.WorkTestReportDTO;
import io.swagger.v3.oas.annotations.media.Schema;
import java.util.List;
import org.jspecify.annotations.NonNull;
import org.jspecify.annotations.Nullable;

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
        @Nullable WorkChangesDTO changes) {}

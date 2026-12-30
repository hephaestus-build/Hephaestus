package de.tum.cit.aet.hephaestus.work.spi;

import de.tum.cit.aet.hephaestus.work.activity.overview.dto.WorkItemDTO;
import de.tum.cit.aet.hephaestus.work.scm.domain.label.LabelInfoDTO;
import java.util.List;
import org.jspecify.annotations.NonNull;
import org.jspecify.annotations.Nullable;

public record GitHubDetailDTO(
        @NonNull WorkItemDTO work,
        @Nullable String body,
        @NonNull List<LabelInfoDTO> labels,
        @Nullable String sourceBranch,
        @Nullable String targetBranch,
        @Nullable WorkCheckRunsDTO checkRuns,
        @Nullable Integer changedFiles,
        @Nullable Integer additions,
        @Nullable Integer deletions,
        @Nullable String headSha,
        @Nullable String commitUrl,
        @Nullable WorkChangesDTO changes) {}

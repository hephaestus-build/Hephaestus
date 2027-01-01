package de.tum.cit.aet.hephaestus.context.integrations.gitlab.entities.items;

import de.tum.cit.aet.hephaestus.context.entities.items.scm.domain.item.ToolWorkRows;
import de.tum.cit.aet.hephaestus.context.entities.items.scm.domain.pullrequest.CheckState;
import de.tum.cit.aet.hephaestus.context.queries.activity.overview.dto.WorkItemRowDTO;
import io.swagger.v3.oas.annotations.media.Schema;
import java.util.List;
import org.jspecify.annotations.NonNull;
import org.jspecify.annotations.Nullable;

/** The rows of the lists at the addresses of GitLab: what every tool says of its work, and what only GitLab says. */
final class GitLabWorkAnswers {
    private GitLabWorkAnswers() {}

    @Schema(name = "GitLabWorkLabel")
    record GitLabWorkLabelDTO(
            @NonNull String name,

            @NonNull @Schema(description = "As GitLab gives it, with or without a leading #")
            String color) {
        static List<GitLabWorkLabelDTO> of(List<ToolWorkRows.Label> labels) {
            return labels.stream()
                    .map(label -> new GitLabWorkLabelDTO(label.name(), label.color()))
                    .toList();
        }
    }

    @Schema(name = "GitLabIssueRow")
    record GitLabIssueRowDTO(
            @NonNull WorkItemRowDTO work,

            @NonNull @Schema(description = "As the list of projects gives it")
            String projectId,

            @Schema(requiredMode = Schema.RequiredMode.REQUIRED)
            int iid,

            @NonNull List<GitLabWorkLabelDTO> labels,

            @Nullable @Schema(description = "The title of its milestone")
            String milestone) {}

    @Schema(name = "GitLabMergeRequestRow")
    record GitLabMergeRequestRowDTO(
            @NonNull WorkItemRowDTO work,

            @NonNull @Schema(description = "As the list of projects gives it")
            String projectId,

            @Schema(requiredMode = Schema.RequiredMode.REQUIRED)
            int iid,

            @Schema(requiredMode = Schema.RequiredMode.REQUIRED)
            boolean draft,

            @NonNull List<GitLabWorkLabelDTO> labels,

            @Nullable @Schema(description = "The title of its milestone")
            String milestone,

            @Nullable @Schema(description = "Absent if you may not read the files")
            String sourceBranch,

            @Nullable @Schema(description = "Absent if you may not read the files")
            String targetBranch,

            @Nullable
            @Schema(
                    description =
                            "The pipeline of the latest commit; absent if it is not known, or if you may not read the files")
            CheckState pipeline,

            @Nullable
            @Schema(
                    description =
                            "Whether it can be merged, in GitLab's own word, such as `not_approved`; absent if GitLab did not say it")
            String mergeStatus,

            @Nullable @Schema(description = "Whether it has the required approvals; absent if GitLab did not say it")
            Boolean approved) {}
}

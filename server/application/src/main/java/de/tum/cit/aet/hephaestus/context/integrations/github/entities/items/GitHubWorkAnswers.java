package de.tum.cit.aet.hephaestus.context.integrations.github.entities.items;

import de.tum.cit.aet.hephaestus.context.entities.items.scm.domain.item.ToolWorkRows;
import de.tum.cit.aet.hephaestus.context.entities.items.scm.domain.pullrequest.CheckState;
import de.tum.cit.aet.hephaestus.context.entities.items.scm.domain.pullrequest.ReviewDecision;
import de.tum.cit.aet.hephaestus.context.queries.activity.overview.dto.WorkItemRowDTO;
import io.swagger.v3.oas.annotations.media.Schema;
import java.util.List;
import org.jspecify.annotations.NonNull;
import org.jspecify.annotations.Nullable;

/** The rows of the lists at the addresses of GitHub: what every tool says of its work, and what only GitHub says. */
final class GitHubWorkAnswers {
    private GitHubWorkAnswers() {}

    @Schema(name = "GitHubWorkLabel")
    record GitHubWorkLabelDTO(
            @NonNull String name,

            @NonNull @Schema(description = "As GitHub gives it, with or without a leading #")
            String color) {
        static List<GitHubWorkLabelDTO> of(List<ToolWorkRows.Label> labels) {
            return labels.stream()
                    .map(label -> new GitHubWorkLabelDTO(label.name(), label.color()))
                    .toList();
        }
    }

    @Schema(name = "GitHubIssueRow")
    record GitHubIssueRowDTO(
            @NonNull WorkItemRowDTO work,

            @NonNull @Schema(description = "As the list of repositories gives it")
            String repositoryId,

            @Schema(requiredMode = Schema.RequiredMode.REQUIRED)
            int number,

            @NonNull List<GitHubWorkLabelDTO> labels,

            @Nullable @Schema(description = "The title of its milestone")
            String milestone) {}

    @Schema(name = "GitHubPullRequestRow")
    record GitHubPullRequestRowDTO(
            @NonNull WorkItemRowDTO work,

            @NonNull @Schema(description = "As the list of repositories gives it")
            String repositoryId,

            @Schema(requiredMode = Schema.RequiredMode.REQUIRED)
            int number,

            @Schema(requiredMode = Schema.RequiredMode.REQUIRED)
            boolean draft,

            @NonNull List<GitHubWorkLabelDTO> labels,

            @Nullable @Schema(description = "The title of its milestone")
            String milestone,

            @Nullable @Schema(description = "Absent if you may not read the files")
            String sourceBranch,

            @Nullable @Schema(description = "Absent if you may not read the files")
            String targetBranch,

            @Nullable
            @Schema(
                    description =
                            "The checks of the latest commit; absent if they are not known, or if you may not read the files")
            CheckState checks,

            @Nullable @Schema(description = "What the reviews decide so far; absent if GitHub gives no decision")
            ReviewDecision reviewDecision) {}
}

package de.tum.cit.aet.hephaestus.reviews.requests;

import com.fasterxml.jackson.annotation.JsonInclude;
import io.swagger.v3.oas.annotations.media.Schema;
import io.swagger.v3.oas.annotations.media.Schema.RequiredMode;
import java.util.List;
import java.util.Map;
import java.util.stream.Collectors;
import org.jspecify.annotations.NonNull;

@JsonInclude(JsonInclude.Include.ALWAYS)
@Schema(description = "Who and what Hephaestus reviews in this workspace")
public record ReviewSettingsDTO(
        @NonNull @Schema(description = "Strong entity tag to send in If-Match when updating this rollout")
        String etag,

        @NonNull
        @Schema(description = "Explicit all-or-selected repository and person coverage. Selected-empty means nobody.")
        WorkspaceReviewScopeDTO reviewScope,

        @NonNull PracticeReviewScopeSummaryDTO scopeSummary,

        @NonNull
        @Schema(
                description =
                        "Repository-root Ant-style generated-path patterns, keyed by monitored repository item ID")
        Map<String, List<String>> generatedPaths,

        @Schema(
                requiredMode = RequiredMode.REQUIRED,
                description =
                        "Whether Reviews are on for the workspace. No workflow reviews anything while they are off")
        boolean on,

        @Schema(
                requiredMode = RequiredMode.REQUIRED,
                description =
                        "Whether Reviews are off for the whole organization. The settings of the workspace then have"
                                + " no effect, and they stay as they are")
        boolean offForOrganization) {
    public ReviewSettingsDTO {
        generatedPaths = generatedPaths.entrySet().stream()
                .collect(Collectors.toUnmodifiableMap(Map.Entry::getKey, e -> List.copyOf(e.getValue())));
    }
}

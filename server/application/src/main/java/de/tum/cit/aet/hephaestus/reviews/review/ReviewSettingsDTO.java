package de.tum.cit.aet.hephaestus.reviews.review;

import com.fasterxml.jackson.annotation.JsonInclude;
import io.swagger.v3.oas.annotations.media.Schema;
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
        Map<String, List<String>> generatedPaths) {
    public ReviewSettingsDTO {
        generatedPaths = generatedPaths.entrySet().stream()
                .collect(Collectors.toUnmodifiableMap(Map.Entry::getKey, e -> List.copyOf(e.getValue())));
    }
}

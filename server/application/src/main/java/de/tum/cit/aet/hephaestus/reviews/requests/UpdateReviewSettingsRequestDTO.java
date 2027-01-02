package de.tum.cit.aet.hephaestus.reviews.requests;

import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.Valid;
import java.util.List;
import java.util.Map;
import org.jspecify.annotations.Nullable;

public record UpdateReviewSettingsRequestDTO(
        @Schema(description = "Replaces repository and person coverage wholesale. Null leaves it unchanged.")
        @Valid
        @Nullable
        WorkspaceReviewScopeDTO reviewScope,

        @Schema(
                description =
                        "Patch generated-path patterns per monitored repository. An empty list clears that repository."
                                + " Null leaves all unchanged.")
        @Nullable
        Map<String, List<String>> generatedPaths) {}

package de.tum.cit.aet.hephaestus.practices.review.dto;

import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.constraints.AssertTrue;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;
import org.jspecify.annotations.Nullable;

/**
 * A request to try one practice on one item: name the item by its id or by its address, not both. Team work also names
 * its submitted version (ADR 0165, amendment of 2026-12-06).
 */
public record StartTrialRequestDTO(
        @Schema(requiredMode = Schema.RequiredMode.REQUIRED) @NotNull @Pattern(regexp = "^[a-z0-9][a-z0-9-]{0,63}$")
        String practiceSlug,

        @Schema(type = "string", pattern = "^[1-9][0-9]*$") @Pattern(regexp = "^[1-9][0-9]*$") @Nullable
        String itemId,

        @Schema(
                type = "string",
                pattern = "^[1-9][0-9]*$",
                description = "The version to try, current or not; without it the trial tries the current version")
        @Pattern(regexp = "^[1-9][0-9]*$")
        @Nullable
        String practiceVersionId,

        @Schema(description = "The address of a GitHub pull request or issue, or a GitLab merge request or issue")
        @Size(max = 2048)
        @Nullable
        String itemUrl,

        @Schema(
                type = "string",
                format = "uuid",
                description = "For team work, the submitted version to try; the trial reviews exactly this version."
                        + " Other work takes none.")
        @Pattern(regexp = "^[0-9a-f]{8}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{12}$")
        @Nullable
        String itemVersion) {

    @Schema(hidden = true)
    @AssertTrue(message = "Name the item by its id or by its address, not both.")
    public boolean isOneItem() {
        return (itemId == null) != (itemUrl == null);
    }
}

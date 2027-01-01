package de.tum.cit.aet.hephaestus.organizations.workspaces.dto;

import com.fasterxml.jackson.annotation.JsonProperty;
import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.constraints.Size;
import org.jspecify.annotations.Nullable;

/**
 * A workspace's own support resources. The key is required, also as null: a body without it is refused and clears
 * nothing.
 *
 * @param text plain text with links; null or blank: the instance's support resources apply again
 */
public record UpdateSupportResourcesRequestDTO(
        @JsonProperty(required = true)
        @Schema(requiredMode = Schema.RequiredMode.REQUIRED, nullable = true)
        @Nullable
        @Size(max = 4000)
        String text) {}

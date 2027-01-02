package de.tum.cit.aet.hephaestus.learning.entry.dto;

import com.fasterxml.jackson.annotation.JsonInclude;
import com.fasterxml.jackson.annotation.JsonProperty;
import de.tum.cit.aet.hephaestus.platform.web.ClosedInput;
import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Positive;
import org.jspecify.annotations.Nullable;

@JsonInclude(JsonInclude.Include.ALWAYS)
public record SaveLearningDraftRequestDTO(
        @Schema(
                requiredMode = Schema.RequiredMode.REQUIRED,
                nullable = true,
                description = "The revision of the draft that the admin edited, or null to start a draft")
        @JsonProperty(required = true)
        @Nullable
        @Positive
        Integer expectedRevision,

        @Schema(
                requiredMode = Schema.RequiredMode.REQUIRED,
                nullable = true,
                description = "The version in use that a new draft starts from. Null to save a draft that exists")
        @JsonProperty(required = true)
        @Nullable
        @Positive
        Integer currentVersion,

        @Schema(
                description =
                        "As the text said it that the admin edited. If true, place is null and the stored place stays")
        @JsonProperty(required = true)
        boolean placeHidden,

        @JsonProperty(required = true) @NotNull @Valid LearningContentDTO content)
        implements ClosedInput {}

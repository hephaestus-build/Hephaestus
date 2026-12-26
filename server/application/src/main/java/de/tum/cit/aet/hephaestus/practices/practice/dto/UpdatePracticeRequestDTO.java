package de.tum.cit.aet.hephaestus.practices.practice.dto;

import com.fasterxml.jackson.annotation.JsonInclude;
import com.fasterxml.jackson.annotation.JsonProperty;
import de.tum.cit.aet.hephaestus.practices.version.ClosedPracticeInput;
import de.tum.cit.aet.hephaestus.practices.version.dto.PracticeDefinitionInputDTO;
import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;
import org.jspecify.annotations.Nullable;

@JsonInclude(JsonInclude.Include.ALWAYS)
public record UpdatePracticeRequestDTO(
        @JsonProperty(required = true) @NotNull @Valid PracticeDefinitionInputDTO definition,

        @Schema(pattern = "^[1-9][0-9]*$", requiredMode = Schema.RequiredMode.REQUIRED)
        @JsonProperty(required = true)
        @NotNull
        @Pattern(regexp = "[1-9][0-9]*")
        String expectedVersionId,

        @Schema(
                requiredMode = Schema.RequiredMode.NOT_REQUIRED,
                description = "Omit to keep the current group. Set groupSlug to null to unassign the practice.")
        @JsonInclude(JsonInclude.Include.NON_NULL)
        @Valid
        @Nullable
        BindPracticeGroupRequestDTO placement)
        implements ClosedPracticeInput {}

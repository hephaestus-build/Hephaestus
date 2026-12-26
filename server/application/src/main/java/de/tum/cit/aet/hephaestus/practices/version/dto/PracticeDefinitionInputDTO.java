package de.tum.cit.aet.hephaestus.practices.version.dto;

import com.fasterxml.jackson.annotation.JsonInclude;
import com.fasterxml.jackson.annotation.JsonProperty;
import com.fasterxml.jackson.annotation.JsonSetter;
import com.fasterxml.jackson.annotation.Nulls;
import de.tum.cit.aet.hephaestus.practices.version.AppliesWhen;
import de.tum.cit.aet.hephaestus.practices.version.ClosedPracticeInput;
import de.tum.cit.aet.hephaestus.practices.version.PracticeDefinition;
import de.tum.cit.aet.hephaestus.practices.version.PracticeGuidance;
import de.tum.cit.aet.hephaestus.practices.version.PracticeQuestion;
import de.tum.cit.aet.hephaestus.practices.version.PracticeReads;
import de.tum.cit.aet.hephaestus.practices.version.ReviewOn;
import de.tum.cit.aet.hephaestus.practices.version.ScanDefinition;
import de.tum.cit.aet.hephaestus.workspaces.spi.AboutRole;
import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import java.util.List;
import org.jspecify.annotations.Nullable;

@JsonInclude(JsonInclude.Include.ALWAYS)
@Schema(additionalProperties = Schema.AdditionalPropertiesValue.FALSE)
public record PracticeDefinitionInputDTO(
        @JsonProperty(required = true) @NotBlank String name,
        @JsonProperty(required = true) @NotNull @Valid ReviewOn reviewOn,
        @JsonProperty(required = true) @Valid @Nullable AppliesWhen appliesWhen,
        @JsonProperty(required = true) @Nullable AboutRole about,
        @JsonProperty(required = true) @NotNull @Valid PracticeReads reads,
        @JsonProperty(required = true) @NotNull @Valid ReviewedByInputDTO reviewedBy,
        @JsonProperty(required = true) @NotBlank String criteria,
        @JsonProperty(required = true) @Nullable String script,
        @JsonProperty(required = true) @Valid @Nullable ScanDefinition scan,

        @JsonProperty(required = true) @JsonSetter(nulls = Nulls.FAIL)
        boolean lineNotes,

        @JsonProperty(required = true) @NotNull @Valid PracticeGuidance guidance,

        // Absent or null: the practice asks no questions, and Hephaestus reviews it in one free session.
        // Optional, so a client built before questions existed still sends a valid definition.
        @Schema(requiredMode = Schema.RequiredMode.NOT_REQUIRED, nullable = true) @Valid @Nullable
        List<PracticeQuestion> questions)
        implements ClosedPracticeInput {
    public PracticeDefinition toDefinition() {
        return new PracticeDefinition(
                name,
                reviewOn,
                appliesWhen,
                about,
                reads,
                reviewedBy.toReviewedBy(),
                criteria,
                script,
                scan,
                lineNotes,
                guidance,
                questions);
    }
}

package de.tum.cit.aet.hephaestus.learning.version.dto;

import com.fasterxml.jackson.annotation.JsonInclude;
import com.fasterxml.jackson.annotation.JsonProperty;
import com.fasterxml.jackson.annotation.JsonSetter;
import com.fasterxml.jackson.annotation.Nulls;
import de.tum.cit.aet.hephaestus.learning.version.AppliesWhen;
import de.tum.cit.aet.hephaestus.learning.version.ClosedPracticeInput;
import de.tum.cit.aet.hephaestus.learning.version.PracticeDefinition;
import de.tum.cit.aet.hephaestus.learning.version.PracticeGuidance;
import de.tum.cit.aet.hephaestus.learning.version.PracticeReads;
import de.tum.cit.aet.hephaestus.learning.version.ReviewOn;
import de.tum.cit.aet.hephaestus.organizations.workspaces.spi.AboutRole;
import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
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

        @JsonProperty(required = true) @JsonSetter(nulls = Nulls.FAIL)
        boolean commentAtPlace,

        @JsonProperty(required = true) @NotNull @Valid PracticeGuidance guidance)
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
                commentAtPlace,
                guidance);
    }
}

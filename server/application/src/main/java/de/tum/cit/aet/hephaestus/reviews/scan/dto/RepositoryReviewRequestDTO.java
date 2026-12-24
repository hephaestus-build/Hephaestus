package de.tum.cit.aet.hephaestus.reviews.scan.dto;

import com.fasterxml.jackson.annotation.JsonFormat;
import com.fasterxml.jackson.annotation.JsonInclude;
import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.constraints.DecimalMax;
import jakarta.validation.constraints.DecimalMin;
import jakarta.validation.constraints.Digits;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;
import java.math.BigDecimal;

@JsonInclude(JsonInclude.Include.ALWAYS)
public record RepositoryReviewRequestDTO(
        @Schema(requiredMode = Schema.RequiredMode.REQUIRED, type = "string", pattern = "^[1-9][0-9]*$")
        @NotNull
        @Pattern(regexp = "[1-9][0-9]*")
        @DecimalMax("9223372036854775807")
        String repositoryItemId,

        @Schema(
                requiredMode = Schema.RequiredMode.REQUIRED,
                type = "string",
                description = "The review's cost limit in US dollars")
        @JsonFormat(shape = JsonFormat.Shape.STRING)
        @NotNull
        @Digits(integer = 6, fraction = 4)
        @DecimalMin("0.0001")
        @DecimalMax("100000")
        BigDecimal budgetUsd) {}

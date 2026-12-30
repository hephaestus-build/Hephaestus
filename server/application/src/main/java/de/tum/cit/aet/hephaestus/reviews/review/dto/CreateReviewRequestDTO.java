package de.tum.cit.aet.hephaestus.reviews.review.dto;

import com.fasterxml.jackson.annotation.JsonInclude;
import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;
import org.jspecify.annotations.Nullable;

@JsonInclude(JsonInclude.Include.ALWAYS)
public record CreateReviewRequestDTO(
        @Schema(requiredMode = Schema.RequiredMode.REQUIRED, type = "string", pattern = "^[1-9][0-9]*$")
        @NotNull
        @Pattern(regexp = "^[1-9][0-9]*$")
        String itemId,

        @Schema(
                description = "What the review is asked to look at. The words go to the AI model of the review,"
                        + " so the AI choice of the person who asks decides which model may read them")
        @Nullable
        @Size(max = 4000)
        @Pattern(regexp = "[^\\x00]*")
        String question) {}

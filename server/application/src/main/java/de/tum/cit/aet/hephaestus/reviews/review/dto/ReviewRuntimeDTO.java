package de.tum.cit.aet.hephaestus.reviews.review.dto;

import com.fasterxml.jackson.annotation.JsonInclude;
import io.swagger.v3.oas.annotations.media.Schema;
import java.time.Instant;
import java.util.List;
import org.jspecify.annotations.Nullable;

@JsonInclude(JsonInclude.Include.ALWAYS)
public record ReviewRuntimeDTO(
        @Schema(
                description =
                        "When the review first started. A later attempt does not change it, but replaces the start"
                                + " of its job. Null before the first start, and for a review that did not keep it")
        @Nullable
        Instant firstStartedAt,

        List<ReviewJobDTO> jobs) {
    public ReviewRuntimeDTO {
        jobs = List.copyOf(jobs);
    }
}

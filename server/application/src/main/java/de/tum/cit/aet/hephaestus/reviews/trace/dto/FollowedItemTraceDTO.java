package de.tum.cit.aet.hephaestus.reviews.trace.dto;

import com.fasterxml.jackson.annotation.JsonInclude;
import de.tum.cit.aet.hephaestus.reviews.result.dto.ResultListDTO;
import de.tum.cit.aet.hephaestus.reviews.review.dto.ReviewLiveDTO;
import de.tum.cit.aet.hephaestus.reviews.review.dto.ReviewRefDTO;
import de.tum.cit.aet.hephaestus.work.api.ItemRefDTO;
import io.swagger.v3.oas.annotations.media.Schema;
import java.util.List;

@Schema(description = "The trace of a review of your work, with the progress that the stream beside this read follows")
@JsonInclude(JsonInclude.Include.ALWAYS)
public record FollowedItemTraceDTO(
        @Schema(requiredMode = Schema.RequiredMode.REQUIRED) ItemRefDTO item,
        @Schema(requiredMode = Schema.RequiredMode.REQUIRED) ReviewRefDTO review,
        @Schema(requiredMode = Schema.RequiredMode.REQUIRED) List<OwnItemEventDTO> events,
        @Schema(requiredMode = Schema.RequiredMode.REQUIRED) List<ResultListDTO> results,
        @Schema(requiredMode = Schema.RequiredMode.REQUIRED) ReviewLiveDTO live) {
    public FollowedItemTraceDTO {
        events = List.copyOf(events);
        results = List.copyOf(results);
    }

    public static FollowedItemTraceDTO of(OwnItemTraceDTO trace, ReviewLiveDTO live) {
        return new FollowedItemTraceDTO(trace.item(), trace.review(), trace.events(), trace.results(), live);
    }
}

package de.tum.cit.aet.hephaestus.reviews.requests.spi;

import com.fasterxml.jackson.annotation.JsonProperty;
import java.util.List;

/** Physical lines of the annotated patch, whose digest identifies the version read by this session. */
public record DiffReviewScope(
        @JsonProperty(required = true) String chosenBy,
        @JsonProperty(required = true) int filesIn,
        @JsonProperty(required = true) int filesOut,
        @JsonProperty(required = true) int linesIn,
        @JsonProperty(required = true) int linesOut,
        @JsonProperty(required = true) String leftOut,
        @JsonProperty(required = true) List<String> excludedPaths,
        @JsonProperty(required = true) String version,
        @JsonProperty(required = true) List<Range> ranges) {
    public DiffReviewScope {
        excludedPaths = List.copyOf(excludedPaths);
        ranges = List.copyOf(ranges);
    }

    public record Range(
            @JsonProperty(required = true) int start,
            @JsonProperty(required = true) int end) {}
}

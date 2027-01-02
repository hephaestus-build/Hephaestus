package de.tum.cit.aet.hephaestus.learning.entry.dto;

import com.fasterxml.jackson.annotation.JsonInclude;
import com.fasterxml.jackson.annotation.JsonProperty;
import de.tum.cit.aet.hephaestus.learning.LearningSource;
import de.tum.cit.aet.hephaestus.platform.web.Storable;
import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.Valid;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;
import java.util.Comparator;
import java.util.List;
import org.jspecify.annotations.Nullable;

/** What an admin writes of an entry. One version holds all of it, and a draft can be unfinished. */
@JsonInclude(JsonInclude.Include.ALWAYS)
public record LearningContentDTO(
        @JsonProperty(required = true) @NotBlank @Size(max = MAX_NAME) @Storable
        String name,

        @JsonProperty(required = true) @NotNull @Size(max = MAX_SUMMARY) @Storable
        String summary,

        @Schema(requiredMode = Schema.RequiredMode.REQUIRED, nullable = true)
        @JsonProperty(required = true)
        @Nullable
        @Size(max = MAX_PAGE)
        @Storable
        String page,

        @JsonProperty(required = true) @NotNull @Size(max = MAX_PICTURES)
        List<@NotNull @Valid LearningPictureDTO> pictures,

        @Schema(
                requiredMode = Schema.RequiredMode.REQUIRED,
                nullable = true,
                description =
                        "How someone notices that the activity worked. Only of an activity, and needed to publish it")
        @JsonProperty(required = true)
        @Nullable
        @Size(max = MAX_DONE_WHEN)
        @Storable
        String doneWhen,

        @Schema(requiredMode = Schema.RequiredMode.REQUIRED, nullable = true, description = "Only of an activity")
        @JsonProperty(required = true)
        @Nullable
        @Min(1)
        @Max(MAX_MINUTES)
        Integer minutes,

        @Schema(
                requiredMode = Schema.RequiredMode.REQUIRED,
                nullable = true,
                description = "Only of a resource, and always there. It says which one of page, webAddress and place is"
                        + " filled. A practice has its page here")
        @JsonProperty(required = true)
        @Nullable
        LearningSource source,

        @Schema(
                requiredMode = Schema.RequiredMode.REQUIRED,
                nullable = true,
                description = "With source WEB. https only")
        @JsonProperty(required = true)
        @Nullable
        @Size(max = MAX_WEB_ADDRESS)
        @Storable
        String webAddress,

        @Schema(requiredMode = Schema.RequiredMode.REQUIRED, nullable = true, description = "With source ITEM")
        @JsonProperty(required = true)
        @Nullable
        @Valid
        LearningPlaceDTO place) {
    public static final int MAX_NAME = 128;
    public static final int MAX_SUMMARY = 300;
    public static final int MAX_PAGE = 12_000;
    public static final int MAX_PICTURES = 4;
    public static final int MAX_DONE_WHEN = 300;
    public static final int MAX_MINUTES = 600;
    public static final int MAX_WEB_ADDRESS = 2048;

    /** Two texts are equal when they say and show the same: the order in which the pictures arrive means nothing. */
    public LearningContentDTO {
        page = given(page);
        doneWhen = given(doneWhen);
        webAddress = given(webAddress);
        pictures = pictures.stream()
                .sorted(Comparator.comparing(LearningPictureDTO::fileName))
                .toList();
    }

    public LearningContentDTO at(@Nullable LearningPlaceDTO other) {
        return new LearningContentDTO(name, summary, page, pictures, doneWhen, minutes, source, webAddress, other);
    }

    private static @Nullable String given(@Nullable String text) {
        return text == null || text.isBlank() ? null : text;
    }
}

package de.tum.cit.aet.hephaestus.learning.material.dto;

import com.fasterxml.jackson.annotation.JsonInclude;
import com.fasterxml.jackson.annotation.JsonProperty;
import de.tum.cit.aet.hephaestus.platform.web.Storable;
import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;
import java.util.Comparator;
import java.util.List;
import org.jspecify.annotations.Nullable;

/** The words of an entry. A draft can lack a summary and a page; a published material has both. */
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
        List<@NotNull @Valid LearningPictureDTO> pictures) {
    public static final int MAX_NAME = 128;
    public static final int MAX_SUMMARY = 300;
    public static final int MAX_PAGE = 12_000;
    public static final int MAX_PICTURES = 4;

    /** Two texts are equal when they say and show the same: the order in which the pictures arrive means nothing. */
    public LearningContentDTO {
        page = page == null || page.isBlank() ? null : page;
        pictures = pictures.stream()
                .sorted(Comparator.comparing(LearningPictureDTO::fileName))
                .toList();
    }
}

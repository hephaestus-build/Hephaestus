package de.tum.cit.aet.hephaestus.learning.material.dto;

import com.fasterxml.jackson.annotation.JsonInclude;
import io.swagger.v3.oas.annotations.media.Schema;
import java.util.List;
import org.jspecify.annotations.Nullable;

/** The words of one published version. */
@JsonInclude(JsonInclude.Include.ALWAYS)
public record LearningVersionTextDTO(
        int number,
        String name,
        String summary,

        @Schema(requiredMode = Schema.RequiredMode.REQUIRED, nullable = true) @Nullable
        String page,

        List<LearningPictureDTO> pictures) {}

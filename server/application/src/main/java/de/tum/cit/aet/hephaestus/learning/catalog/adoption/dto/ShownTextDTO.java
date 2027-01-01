package de.tum.cit.aet.hephaestus.learning.catalog.adoption.dto;

import com.fasterxml.jackson.annotation.JsonInclude;
import io.swagger.v3.oas.annotations.media.Schema;
import java.util.List;
import org.jspecify.annotations.Nullable;

/** The whole text of an entry, as an admin reads it before people do. */
@JsonInclude(JsonInclude.Include.ALWAYS)
public record ShownTextDTO(
        String name,
        String summary,

        @Schema(requiredMode = Schema.RequiredMode.REQUIRED, nullable = true) @Nullable
        String page,

        List<ShownPictureDTO> pictures) {}

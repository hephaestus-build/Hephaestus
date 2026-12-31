package de.tum.cit.aet.hephaestus.practices.practice.dto;

import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;
import java.util.Map;

@Schema(description = "The files of one practice folder, by path relative to the folder")
public record PracticeFileCheckRequestDTO(
        @NotNull
        @Size(min = 1, max = MAX_FILES)
        @Schema(
                description = "File contents by path, such as practice.md, guide.md, visual.svg,"
                        + " figures/<name>.svg and workflow.ts")
        Map<@Size(max = 128) String, @NotNull @Size(max = 786_432) String> files) {
    /** An older version could have 64 workflow files. Its folder gets the name of each file to remove. */
    public static final int MAX_FILES = 72;
}

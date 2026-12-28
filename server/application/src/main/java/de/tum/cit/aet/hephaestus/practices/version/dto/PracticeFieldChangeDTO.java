package de.tum.cit.aet.hephaestus.practices.version.dto;

import io.swagger.v3.oas.annotations.media.Schema;
import org.jspecify.annotations.NonNull;
import org.jspecify.annotations.Nullable;

/** A field that is no text, such as the read sources, has its JSON as value. */
@Schema(description = "One field that differs between two versions of a practice")
public record PracticeFieldChangeDTO(
        @Schema(
                description = "Extensible enum: a field of the definition or WORKFLOW. A client must accept other"
                        + " values.",
                examples = {"CRITERIA", "READS", "WORKFLOW"})
        @NonNull
        String field,

        @Schema(description = "The earlier value; absent when there was none") @Nullable
        String before,

        @Schema(description = "The later value; absent when there is none") @Nullable
        String after) {
    public static final String WORKFLOW = "WORKFLOW";
}

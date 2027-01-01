package de.tum.cit.aet.hephaestus.learning.material.dto;

import com.fasterxml.jackson.annotation.JsonInclude;
import de.tum.cit.aet.hephaestus.learning.material.contract.LearningKind;
import de.tum.cit.aet.hephaestus.learning.material.contract.LearningRefDTO;
import de.tum.cit.aet.hephaestus.learning.material.contract.LearningState;
import io.swagger.v3.oas.annotations.media.Schema;
import java.util.List;
import org.jspecify.annotations.Nullable;

/** One entry in any state, as an admin works on it. */
@JsonInclude(JsonInclude.Include.ALWAYS)
public record ManagedLearningEntryDTO(
        String key,
        LearningKind kind,
        String name,
        LearningState state,

        @Schema(requiredMode = Schema.RequiredMode.REQUIRED, nullable = true) @Nullable
        String icon,

        @Schema(requiredMode = Schema.RequiredMode.REQUIRED, nullable = true) @Nullable
        String color,

        @Schema(
                requiredMode = Schema.RequiredMode.REQUIRED,
                nullable = true,
                description = "The place of a competency. Material has its place in each of its competencies")
        @Nullable
        Integer position,

        @Schema(
                requiredMode = Schema.RequiredMode.REQUIRED,
                nullable = true,
                description = "The number of the version in use. Null if nobody published the entry")
        @Nullable
        Integer currentVersion,

        Origin origin,

        @Schema(description = "The catalog has other words than those that the workspace last took or declined")
        boolean releaseOffered,

        @Schema(requiredMode = Schema.RequiredMode.REQUIRED, nullable = true) @Nullable
        LearningDraftInfoDTO draft,

        List<LearningRefDTO> material,
        List<LearningRefDTO> competencies) {
    public ManagedLearningEntryDTO withDraft(LearningDraftInfoDTO info) {
        return new ManagedLearningEntryDTO(
                key,
                kind,
                name,
                state,
                icon,
                color,
                position,
                currentVersion,
                origin,
                releaseOffered,
                info,
                material,
                competencies);
    }

    public enum Origin {
        OWN,
        CATALOG,
        /** It came from the catalog and has other words now. */
        CHANGED_HERE
    }
}

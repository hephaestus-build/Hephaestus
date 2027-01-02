package de.tum.cit.aet.hephaestus.learning.entry.dto;

import com.fasterxml.jackson.annotation.JsonInclude;
import de.tum.cit.aet.hephaestus.learning.LearningKind;
import de.tum.cit.aet.hephaestus.learning.LearningLink;
import de.tum.cit.aet.hephaestus.learning.LearningRefDTO;
import de.tum.cit.aet.hephaestus.learning.LearningState;
import de.tum.cit.aet.hephaestus.learning.LearningType;
import io.swagger.v3.oas.annotations.media.Schema;
import java.util.List;
import org.jspecify.annotations.Nullable;

/** One entry in any state, as an admin works on it. */
@JsonInclude(JsonInclude.Include.ALWAYS)
public record ManagedLearningEntryDTO(
        String key,
        LearningKind kind,
        LearningType type,
        String name,
        LearningState state,

        @Schema(requiredMode = Schema.RequiredMode.REQUIRED, nullable = true) @Nullable
        String icon,

        @Schema(requiredMode = Schema.RequiredMode.REQUIRED, nullable = true) @Nullable
        String color,

        @Schema(
                requiredMode = Schema.RequiredMode.REQUIRED,
                nullable = true,
                description =
                        "The place of a competency. Every other entry has its place in helpedBy of what it helps with")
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

        @Schema(description = "In every state") List<LearningRefDTO> helpsWith,

        @Schema(description = "In every state and in their order")
        List<LearningRefDTO> helpedBy,

        @Schema(description = "What names the entry outside of Learning. It can only be deleted when this is empty")
        List<LearningLink> namedBy) {
    public ManagedLearningEntryDTO withDraft(LearningDraftInfoDTO info) {
        return new ManagedLearningEntryDTO(
                key,
                kind,
                type,
                name,
                state,
                icon,
                color,
                position,
                currentVersion,
                origin,
                releaseOffered,
                info,
                helpsWith,
                helpedBy,
                namedBy);
    }

    public enum Origin {
        OWN,
        CATALOG,
        /** It came from the catalog and has other words now. */
        CHANGED_HERE
    }
}

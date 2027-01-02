package de.tum.cit.aet.hephaestus.learning.version.dto;

import com.fasterxml.jackson.annotation.JsonInclude;
import de.tum.cit.aet.hephaestus.accounts.identities.dto.AccountRefDTO;
import de.tum.cit.aet.hephaestus.learning.version.PracticeDefinition;
import de.tum.cit.aet.hephaestus.learning.version.PracticeDefinitionField;
import io.swagger.v3.oas.annotations.media.Schema;
import java.time.Instant;
import java.util.List;
import org.jspecify.annotations.Nullable;

@JsonInclude(JsonInclude.Include.ALWAYS)
public record PracticeVersionDTO(
        @Schema(pattern = "^[1-9][0-9]*$", requiredMode = Schema.RequiredMode.REQUIRED)
        String id,

        int number,

        @Schema(requiredMode = Schema.RequiredMode.REQUIRED, nullable = true) @Nullable
        String name,

        @Schema(requiredMode = Schema.RequiredMode.REQUIRED, nullable = true) @Nullable
        PracticeDefinition definition,

        String reviewDigest,
        Instant createdAt,

        @Schema(requiredMode = Schema.RequiredMode.REQUIRED, nullable = true) @Nullable
        AccountRefDTO createdBy,

        List<PracticeDefinitionField> changed,
        boolean reviewChanged,

        @Schema(
                requiredMode = Schema.RequiredMode.REQUIRED,
                nullable = true,
                description = "The commit that this version was read at when it came from a repository; null for"
                        + " every other version and for every new one")
        @Nullable
        String sourceCommit,

        @JsonInclude(JsonInclude.Include.NON_NULL) @Schema(requiredMode = Schema.RequiredMode.NOT_REQUIRED) @Nullable
        PracticePackageChangesDTO packageChanges,

        @Schema(
                requiredMode = Schema.RequiredMode.NOT_REQUIRED,
                description = "Where the version stands. The history and the workflow of a practice have it; a list of"
                        + " practices leaves it out")
        @JsonInclude(JsonInclude.Include.NON_NULL)
        @Nullable
        PracticeVersionStatusDTO status) {
    public PracticeVersionDTO {
        changed = List.copyOf(changed);
    }

    public PracticeVersionDTO withStatus(PracticeVersionStatusDTO known) {
        return new PracticeVersionDTO(
                id,
                number,
                name,
                definition,
                reviewDigest,
                createdAt,
                createdBy,
                changed,
                reviewChanged,
                sourceCommit,
                packageChanges,
                known);
    }
}

package de.tum.cit.aet.hephaestus.learning.practice.dto;

import com.fasterxml.jackson.annotation.JsonInclude;
import de.tum.cit.aet.hephaestus.accounts.identities.dto.AccountRefDTO;
import de.tum.cit.aet.hephaestus.learning.version.dto.PracticeFieldChangeDTO;
import io.swagger.v3.oas.annotations.media.Schema;
import java.util.List;
import org.jspecify.annotations.NonNull;
import org.jspecify.annotations.Nullable;

@JsonInclude(JsonInclude.Include.NON_NULL)
@Schema(description = "A practice that changed after the client read it")
public record PracticeConflictDTO(
        @NonNull String practiceSlug,

        @Schema(description = "The version that the request named") @NonNull
        String expectedVersionId,

        @NonNull String currentVersionId,

        @Schema(description = "Who saved the current version; absent when nobody is recorded") @Nullable
        AccountRefDTO by,

        @Schema(
                description = "What differs between both versions. Empty if the request named no version of this"
                        + " practice; absent for a client that gets only the versions")
        @Nullable
        List<PracticeFieldChangeDTO> changed) {
    public PracticeConflictDTO {
        changed = changed == null ? null : List.copyOf(changed);
    }

    /** Names the versions only: neither who saved the current one nor what is in it. */
    public PracticeConflictDTO versionsOnly() {
        return new PracticeConflictDTO(practiceSlug, expectedVersionId, currentVersionId, null, null);
    }
}

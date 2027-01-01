package de.tum.cit.aet.hephaestus.learning.material.dto;

import com.fasterxml.jackson.annotation.JsonInclude;
import de.tum.cit.aet.hephaestus.accounts.auth.dto.AccountRefDTO;
import io.swagger.v3.oas.annotations.media.Schema;
import java.time.Instant;
import org.jspecify.annotations.Nullable;

@JsonInclude(JsonInclude.Include.ALWAYS)
public record LearningDraftInfoDTO(
        @Schema(description = "Counts the saves of the draft. Send it with the next save")
        int revision,

        Instant updatedAt,

        @Schema(requiredMode = Schema.RequiredMode.REQUIRED, nullable = true) @Nullable
        AccountRefDTO updatedBy) {}

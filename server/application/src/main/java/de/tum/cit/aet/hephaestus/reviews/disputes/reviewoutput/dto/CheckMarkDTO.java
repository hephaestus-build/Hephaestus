package de.tum.cit.aet.hephaestus.reviews.disputes.reviewoutput.dto;

import com.fasterxml.jackson.annotation.JsonInclude;
import de.tum.cit.aet.hephaestus.accounts.identities.dto.AccountRefDTO;
import de.tum.cit.aet.hephaestus.reviews.checks.spi.CheckMarkKind;
import io.swagger.v3.oas.annotations.media.Schema;
import java.time.Instant;
import java.util.UUID;
import org.jspecify.annotations.Nullable;

@JsonInclude(JsonInclude.Include.ALWAYS)
public record CheckMarkDTO(
        @Schema(requiredMode = Schema.RequiredMode.REQUIRED) UUID id,
        @Schema(requiredMode = Schema.RequiredMode.REQUIRED) UUID checkId,
        @Schema(requiredMode = Schema.RequiredMode.REQUIRED) CheckMarkKind kind,
        @Schema(requiredMode = Schema.RequiredMode.REQUIRED) String reason,

        @Schema(requiredMode = Schema.RequiredMode.REQUIRED) @Nullable
        AccountRefDTO createdBy,

        @Schema(requiredMode = Schema.RequiredMode.REQUIRED) Instant createdAt,

        @Schema(requiredMode = Schema.RequiredMode.REQUIRED) @Nullable
        AccountRefDTO removedBy,

        @Schema(requiredMode = Schema.RequiredMode.REQUIRED) @Nullable
        Instant removedAt,

        @Schema(requiredMode = Schema.RequiredMode.REQUIRED) @Nullable
        String removalReason) {}

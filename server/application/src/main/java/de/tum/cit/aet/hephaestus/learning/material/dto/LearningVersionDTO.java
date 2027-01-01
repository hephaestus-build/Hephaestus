package de.tum.cit.aet.hephaestus.learning.material.dto;

import com.fasterxml.jackson.annotation.JsonInclude;
import de.tum.cit.aet.hephaestus.accounts.identities.dto.AccountRefDTO;
import io.swagger.v3.oas.annotations.media.Schema;
import java.time.Instant;
import org.jspecify.annotations.Nullable;

/** A published version. It stays as it is, also after a newer one. {@link LearningVersionTextDTO} has its page. */
@JsonInclude(JsonInclude.Include.ALWAYS)
public record LearningVersionDTO(
        int number,
        String name,
        String summary,
        Instant publishedAt,

        @Schema(requiredMode = Schema.RequiredMode.REQUIRED, nullable = true) @Nullable
        AccountRefDTO createdBy,

        boolean current,
        boolean fromCatalog,

        @Schema(requiredMode = Schema.RequiredMode.REQUIRED, nullable = true) @Nullable
        String sourceCommit) {}

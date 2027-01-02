package de.tum.cit.aet.hephaestus.mentoring.conversations.feedback.dto;

import com.fasterxml.jackson.annotation.JsonInclude;
import de.tum.cit.aet.hephaestus.context.commands.spi.FeedbackCopyKind;
import de.tum.cit.aet.hephaestus.context.commands.spi.FeedbackCopyState;
import de.tum.cit.aet.hephaestus.context.entities.items.evidence.CitationSide;
import de.tum.cit.aet.hephaestus.mentoring.conversations.feedback.FeedbackCopyReadback;
import de.tum.cit.aet.hephaestus.mentoring.conversations.spi.FeedbackStopReason;
import io.swagger.v3.oas.annotations.media.Schema;
import java.time.Instant;
import java.util.UUID;
import org.jspecify.annotations.Nullable;

@JsonInclude(JsonInclude.Include.ALWAYS)
public record FeedbackCopyDTO(
        @Schema(requiredMode = Schema.RequiredMode.REQUIRED) UUID id,
        @Schema(requiredMode = Schema.RequiredMode.REQUIRED) FeedbackCopyKind kind,
        @Schema(requiredMode = Schema.RequiredMode.REQUIRED) int position,

        @Schema(requiredMode = Schema.RequiredMode.REQUIRED) @Nullable
        String body,

        @Schema(requiredMode = Schema.RequiredMode.REQUIRED) @Nullable
        String path,

        @Schema(requiredMode = Schema.RequiredMode.REQUIRED) @Nullable
        Integer startLine,

        @Schema(requiredMode = Schema.RequiredMode.REQUIRED) @Nullable
        Integer endLine,

        @Schema(requiredMode = Schema.RequiredMode.REQUIRED) @Nullable
        CitationSide side,

        @Schema(requiredMode = Schema.RequiredMode.REQUIRED) FeedbackCopyState state,

        @Schema(requiredMode = Schema.RequiredMode.REQUIRED) @Nullable
        Instant writeStartedAt,

        @Schema(requiredMode = Schema.RequiredMode.REQUIRED) @Nullable
        String externalUrl,

        @Schema(requiredMode = Schema.RequiredMode.REQUIRED) @Nullable
        String externalRef,

        @Schema(requiredMode = Schema.RequiredMode.REQUIRED) @Nullable
        Instant postedAt,

        @Schema(requiredMode = Schema.RequiredMode.REQUIRED) @Nullable
        FeedbackStopReason stopReason,

        @Schema(requiredMode = Schema.RequiredMode.REQUIRED) @Nullable
        String lastError,

        @Schema(requiredMode = Schema.RequiredMode.REQUIRED) @Nullable
        FeedbackCopyReadback readback) {}

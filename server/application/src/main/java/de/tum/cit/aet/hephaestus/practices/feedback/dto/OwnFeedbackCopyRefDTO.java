package de.tum.cit.aet.hephaestus.practices.feedback.dto;

import de.tum.cit.aet.hephaestus.core.web.LabelDTO;
import de.tum.cit.aet.hephaestus.practices.spi.FeedbackCopyKind;
import de.tum.cit.aet.hephaestus.practices.spi.PracticeLabels;
import io.swagger.v3.oas.annotations.media.Schema;
import java.time.Instant;
import java.util.UUID;
import org.jspecify.annotations.Nullable;

public record OwnFeedbackCopyRefDTO(
        @Schema(requiredMode = Schema.RequiredMode.REQUIRED) UUID id,
        @Schema(requiredMode = Schema.RequiredMode.REQUIRED) FeedbackCopyKind kind,

        @Nullable String externalUrl,

        @Schema(requiredMode = Schema.RequiredMode.REQUIRED) Instant postedAt,
        LabelDTO kindLabel) {

    public OwnFeedbackCopyRefDTO(UUID id, FeedbackCopyKind kind, @Nullable String externalUrl, Instant postedAt) {
        this(id, kind, externalUrl, postedAt, PracticeLabels.feedbackCopyKind(kind));
    }
}

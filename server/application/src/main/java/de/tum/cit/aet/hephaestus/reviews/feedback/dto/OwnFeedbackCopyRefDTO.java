package de.tum.cit.aet.hephaestus.reviews.feedback.dto;

import de.tum.cit.aet.hephaestus.delivery.spi.FeedbackCopyKind;
import de.tum.cit.aet.hephaestus.platform.web.LabelDTO;
import de.tum.cit.aet.hephaestus.reviews.spi.PracticeLabels;
import io.swagger.v3.oas.annotations.media.Schema;
import java.time.Instant;
import java.util.UUID;
import org.jspecify.annotations.Nullable;
import org.springframework.modulith.NamedInterface;

@NamedInterface(name = "result", propagate = false)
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

package de.tum.cit.aet.hephaestus.reviews.checks.feedback.dto;

import de.tum.cit.aet.hephaestus.context.commands.spi.FeedbackCopyKind;
import de.tum.cit.aet.hephaestus.platform.web.LabelDTO;
import io.swagger.v3.oas.annotations.media.Schema;
import java.time.Instant;
import java.util.UUID;
import org.jspecify.annotations.Nullable;
import org.springframework.modulith.NamedInterface;

@NamedInterface(name = "check", propagate = false)
public record OwnFeedbackCopyRefDTO(
        @Schema(requiredMode = Schema.RequiredMode.REQUIRED) UUID id,
        @Schema(requiredMode = Schema.RequiredMode.REQUIRED) FeedbackCopyKind kind,

        @Nullable String externalUrl,

        @Schema(requiredMode = Schema.RequiredMode.REQUIRED) Instant postedAt,
        LabelDTO kindLabel) {

    public OwnFeedbackCopyRefDTO(UUID id, FeedbackCopyKind kind, @Nullable String externalUrl, Instant postedAt) {
        this(id, kind, externalUrl, postedAt, kind.label());
    }
}

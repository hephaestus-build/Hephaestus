package de.tum.cit.aet.hephaestus.mentoring.settings;

import de.tum.cit.aet.hephaestus.reviews.spi.PracticeDeliveryStatus;
import io.swagger.v3.oas.annotations.media.Schema;
import org.jspecify.annotations.Nullable;

@Schema(description = "Update what a workspace sets for the sending of its feedback. Null fields unchanged.")
public record UpdateFeedbackSettingsRequestDTO(
        @Schema(description = "Pause or activate external feedback. Resume never releases work from an older revision.")
        @Nullable
        PracticeDeliveryStatus deliveryStatus) {}

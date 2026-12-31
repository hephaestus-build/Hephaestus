package de.tum.cit.aet.hephaestus.mentoring.settings;

import de.tum.cit.aet.hephaestus.platform.web.EntityTagPrecondition;
import de.tum.cit.aet.hephaestus.reviews.spi.PracticeDeliveryStatus;
import io.swagger.v3.oas.annotations.media.Schema;
import org.jspecify.annotations.NonNull;

@Schema(description = "What a workspace sets for the sending of its feedback")
public record FeedbackSettingsDTO(
        @NonNull @Schema(description = "Strong entity tag to send in If-Match when updating these settings")
        String etag,

        @NonNull @Schema(description = "Whether new external practice feedback may be sent")
        PracticeDeliveryStatus deliveryStatus) {

    static FeedbackSettingsDTO of(FeedbackSettings settings) {
        return new FeedbackSettingsDTO(
                EntityTagPrecondition.format(String.valueOf(settings.getVersion())), settings.getDeliveryStatus());
    }
}

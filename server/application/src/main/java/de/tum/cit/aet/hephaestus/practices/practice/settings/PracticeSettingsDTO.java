package de.tum.cit.aet.hephaestus.practices.practice.settings;

import com.fasterxml.jackson.annotation.JsonInclude;
import de.tum.cit.aet.hephaestus.platform.web.EntityTagPrecondition;
import de.tum.cit.aet.hephaestus.practices.contract.FeedbackMode;
import de.tum.cit.aet.hephaestus.practices.spi.WorkspaceReviewDefaults;
import io.swagger.v3.oas.annotations.media.Schema;
import org.jspecify.annotations.NonNull;
import org.jspecify.annotations.Nullable;

@JsonInclude(JsonInclude.Include.ALWAYS)
@Schema(description = "What a workspace sets for all its practices: the default in force and the stored choice")
public record PracticeSettingsDTO(
        @NonNull @Schema(description = "Strong entity tag to send in If-Match when updating these settings")
        String etag,

        @NonNull @Schema(description = "The default feedback mode when neither the practice nor its group selects one.")
        FeedbackMode defaultFeedbackMode,

        @Schema(description = "Raw override; null inherits AUTOMATIC with no copy on the work") @Nullable
        FeedbackMode defaultFeedbackModeOverride,

        @NonNull
        @Schema(
                description = "Whether the default lets a copy appear on the work. False keeps Results and the private"
                        + " destinations. A default with no stored mode has it off.")
        Boolean workCopyEnabled) {

    static PracticeSettingsDTO of(PracticeSettings settings) {
        var stored = settings.getDefaultFeedbackMode();
        var inForce = WorkspaceReviewDefaults.of(stored == null ? null : stored.name(), settings.isWorkCopyEnabled());
        return new PracticeSettingsDTO(
                EntityTagPrecondition.format(String.valueOf(settings.getVersion())),
                inForce.defaultFeedbackMode(),
                stored,
                inForce.workCopyEnabled());
    }
}

package de.tum.cit.aet.hephaestus.practices.practice.settings;

import de.tum.cit.aet.hephaestus.practices.contract.FeedbackMode;
import io.swagger.v3.oas.annotations.media.Schema;
import java.util.Set;
import org.jspecify.annotations.Nullable;

/** The reset is applied before the values, so one request can reset the default and choose a new one. */
@Schema(
        description = "Update what a workspace sets for all its practices. Null fields unchanged; 'reset' removes a"
                + " stored choice.")
public record UpdatePracticeSettingsRequestDTO(
        @Schema(
                description =
                        "The default feedback mode. Null leaves it unchanged; DEFAULT_FEEDBACK_MODE in reset removes"
                                + " the stored mode, and Automatic applies with no copy on the work.")
        @Nullable
        FeedbackMode defaultFeedbackMode,

        @Schema(
                description = "Whether the workspace default lets a copy appear on the work. Null leaves it unchanged."
                        + " Turning it on with no stored default mode stores Automatic, the mode a default"
                        + " without a choice already has.")
        @Nullable
        Boolean workCopyEnabled,

        @Schema(description = "Fields whose stored choice is removed") @Nullable
        Set<PracticeSettingsField> reset) {}

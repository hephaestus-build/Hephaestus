package de.tum.cit.aet.hephaestus.practices.practice.mcp;

import de.tum.cit.aet.hephaestus.practices.practice.settings.PracticeSettingsDTO;
import org.jspecify.annotations.Nullable;

/**
 * What the workspace sets for all its practices, as {@code get_practice_settings} and {@code set_default_feedback_mode}
 * return it, under ADR 0110 § Data contract.
 */
record PracticeSettingsProjection(
        String etag,
        String defaultFeedbackMode,
        @Nullable String defaultFeedbackModeOverride,
        boolean workCopyEnabled) {

    static final String SCHEMA = """
            {"type": "object", "additionalProperties": false,
             "required": ["etag", "defaultFeedbackMode", "defaultFeedbackModeOverride", "workCopyEnabled"],
             "properties": {
               "etag": {"type": "string", "description": "Send this with a change to the settings"},
               "defaultFeedbackMode": {"type": "string"},
               "defaultFeedbackModeOverride": {"type": ["string", "null"], "description": "The workspace's own default; null while nobody has chosen one, and then Automatic applies with no copy on the work"},
               "workCopyEnabled": {"type": "boolean", "description": "Whether the workspace default lets a copy appear on the work. A default with no stored mode has it off"}}}
            """;

    static PracticeSettingsProjection of(PracticeSettingsDTO current) {
        var override = current.defaultFeedbackModeOverride();
        return new PracticeSettingsProjection(
                current.etag(),
                current.defaultFeedbackMode().name(),
                override == null ? null : override.name(),
                current.workCopyEnabled());
    }
}

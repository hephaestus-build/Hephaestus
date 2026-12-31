package de.tum.cit.aet.hephaestus.mentoring.mcp;

import de.tum.cit.aet.hephaestus.mentoring.settings.FeedbackSettingsDTO;

/**
 * Whether the workspace sends feedback, as {@code get_feedback_settings} and {@code set_feedback_delivery} return it,
 * under ADR 0110 § Data contract.
 */
record FeedbackSettingsProjection(String etag, String deliveryStatus) {

    static final String SCHEMA = """
            {"type": "object", "additionalProperties": false, "required": ["etag", "deliveryStatus"],
             "properties": {
               "etag": {"type": "string", "description": "Send this with a change to the settings"},
               "deliveryStatus": {"type": "string", "description": "ACTIVE, or PAUSED when no new feedback leaves"}}}
            """;

    static FeedbackSettingsProjection of(FeedbackSettingsDTO current) {
        return new FeedbackSettingsProjection(
                current.etag(), current.deliveryStatus().name());
    }
}

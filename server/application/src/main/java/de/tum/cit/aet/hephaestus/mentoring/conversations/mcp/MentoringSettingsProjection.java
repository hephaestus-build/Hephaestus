package de.tum.cit.aet.hephaestus.mentoring.conversations.mcp;

import de.tum.cit.aet.hephaestus.mentoring.conversations.settings.MentoringSettingsDTO;

/**
 * The switches of the workspace, as {@code get_mentoring_settings} and {@code update_mentoring_settings} return them,
 * under ADR 0110 § Data contract.
 */
record MentoringSettingsProjection(
        boolean sharedConversations, boolean privateConversations, boolean offForOrganization) {
    static final String SCHEMA = """
            {"type": "object", "additionalProperties": false,
             "required": ["sharedConversations", "privateConversations", "offForOrganization"],
             "properties": {
               "sharedConversations": {"type": "boolean", "description": "Whether Hephaestus writes on work and in channels. Each connection has its own switch too"},
               "privateConversations": {"type": "boolean", "description": "Whether a person can talk with Hephaestus alone"},
               "offForOrganization": {"type": "boolean", "description": "True when the two have no effect until an admin of the instance turns Mentoring on"}}}
            """;

    static MentoringSettingsProjection of(MentoringSettingsDTO current) {
        return new MentoringSettingsProjection(
                current.sharedConversations(), current.privateConversations(), current.offForOrganization());
    }
}

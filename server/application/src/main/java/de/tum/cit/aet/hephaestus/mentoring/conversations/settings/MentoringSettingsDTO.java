package de.tum.cit.aet.hephaestus.mentoring.conversations.settings;

import io.swagger.v3.oas.annotations.media.Schema;
import io.swagger.v3.oas.annotations.media.Schema.RequiredMode;

@Schema(description = "Whether Hephaestus takes part in the conversations of a workspace")
public record MentoringSettingsDTO(
        @Schema(
                requiredMode = RequiredMode.REQUIRED,
                description =
                        "Whether Hephaestus writes where everybody who can read the work or the channel can read it")
        boolean sharedConversations,

        @Schema(
                requiredMode = RequiredMode.REQUIRED,
                description = "Whether a person can talk with Hephaestus alone, in the app and in direct messages")
        boolean privateConversations,

        @Schema(
                requiredMode = RequiredMode.REQUIRED,
                description =
                        "Whether Mentoring is off for the whole organization. The values of the workspace then have no"
                                + " effect, and they stay as they are")
        boolean offForOrganization) {
    static MentoringSettingsDTO of(MentoringSwitches read) {
        return new MentoringSettingsDTO(read.workspaceShared(), read.workspacePrivate(), !read.organization());
    }
}

package de.tum.cit.aet.hephaestus.context.integrations.slack.access.preferences;

import io.swagger.v3.oas.annotations.media.Schema;
import org.jspecify.annotations.NonNull;
import org.jspecify.annotations.Nullable;

/**
 * One workspace's Slack preferences of the signed-in person.
 *
 * @param removed whether the Slack connection ended and its data is not erased yet; the person can still turn off the
 *     use of their channel messages, which erases them now, but cannot allow it
 * @param slackAccountConnected whether the person's Slack account is connected to their account now; after a
 *     disconnect they can still turn off the use of their channel messages, and must connect Slack again to allow them
 */
public record WorkspaceSlackPreferencesDTO(
        @NonNull String workspaceSlug,
        @NonNull String workspaceName,
        @NonNull String slackTeamId,
        @Nullable String slackTeamName,
        boolean channelMessagesAllowed,
        long activeMonitoredChannelCount,
        @Schema(requiredMode = Schema.RequiredMode.REQUIRED) boolean directMessagesAllowed,
        @Schema(requiredMode = Schema.RequiredMode.REQUIRED) boolean removed,
        @Schema(requiredMode = Schema.RequiredMode.REQUIRED) boolean slackAccountConnected,

        @Schema(
                description =
                        "Send this value when you allow channel messages or let Hephaestus message you first. Reload if it changes.")
        @Nullable
        String bindingRevision) {}

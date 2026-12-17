package de.tum.cit.aet.hephaestus.integration.slack.preferences;

import io.swagger.v3.oas.annotations.media.Schema;
import org.jspecify.annotations.NonNull;
import org.jspecify.annotations.Nullable;

/**
 * One workspace's Slack preferences of the signed-in person.
 *
 * @param paused whether an admin paused the workspace's Slack connection; a paused workspace is listed only while the
 *     person holds a personal context grant there, so the screen can turn it off
 * @param slackAccountConnected whether the person's Slack account is connected to their account now; after a
 *     disconnect they can still turn off the use of their channel messages, and must connect Slack again to allow them
 */
public record SlackUserWorkspacePreferencesDTO(
        @NonNull String workspaceSlug,
        @NonNull String workspaceName,
        @NonNull String slackTeamId,
        @Nullable String slackTeamName,
        boolean channelMessagesAllowed,
        long activeMonitoredChannelCount,
        @NonNull SlackPersonalContextDTO personalContext,
        @Schema(requiredMode = Schema.RequiredMode.REQUIRED) boolean paused,
        @Schema(requiredMode = Schema.RequiredMode.REQUIRED) boolean slackAccountConnected) {}

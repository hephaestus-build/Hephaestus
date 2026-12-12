package de.tum.cit.aet.hephaestus.integration.slack.preferences;

import io.swagger.v3.oas.annotations.media.Schema;
import org.jspecify.annotations.NonNull;
import org.jspecify.annotations.Nullable;

/**
 * One workspace's Slack preferences of the signed-in person.
 *
 * @param paused whether an admin paused the workspace's Slack connection; a paused workspace is listed only while the
 *     person holds a personal context grant there, so the screen can turn it off
 */
public record SlackUserWorkspacePreferencesDTO(
        @NonNull String workspaceSlug,
        @NonNull String workspaceName,
        @NonNull String slackTeamId,
        @Nullable String slackTeamName,
        boolean channelMessagesAllowed,
        long activeMonitoredChannelCount,
        @NonNull SlackPersonalContextDTO personalContext,
        @Schema(requiredMode = Schema.RequiredMode.REQUIRED) boolean paused) {}

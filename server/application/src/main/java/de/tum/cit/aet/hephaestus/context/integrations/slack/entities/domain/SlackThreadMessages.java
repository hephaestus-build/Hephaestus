package de.tum.cit.aet.hephaestus.context.integrations.slack.entities.domain;

import org.jspecify.annotations.Nullable;

public interface SlackThreadMessages {
    record Changed(long workspaceId, long connectionId, SlackAccess.Selection selection) {}

    /** Rebuild links from the version left after an edit or deletion. */
    void refreshMentions(long workspaceId, String teamId, String channelId, String stamp);

    void upsertOnMessage(
            long workspaceId,
            String teamId,
            String slackChannelId,
            String slackThreadTs,
            String slackTs,
            @Nullable Long authorAccountId);
}

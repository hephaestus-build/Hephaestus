package de.tum.cit.aet.hephaestus.mentoring.integrations.slack.domain;

import org.jspecify.annotations.Nullable;

public interface SlackThreadMessages {
    void upsertOnMessage(
            long workspaceId,
            String teamId,
            String slackChannelId,
            String slackThreadTs,
            String slackTs,
            @Nullable Long authorAccountId);
}

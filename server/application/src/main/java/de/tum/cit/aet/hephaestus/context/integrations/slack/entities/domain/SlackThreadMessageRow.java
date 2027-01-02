package de.tum.cit.aet.hephaestus.context.integrations.slack.entities.domain;

import java.time.Instant;
import org.jspecify.annotations.Nullable;

/**
 * One projected, non-tombstoned turn of a Slack thread — the row that
 * {@link SlackMessageRepository#findThreadMessages} returns, in the order of its columns. {@code authorAccountId} is
 * {@code null} when the Slack sender never linked to a workspace member. {@code text} is {@code null} only when the
 * author chose No AI: such a turn may be marked, and nothing else about it may be shown.
 */
public record SlackThreadMessageRow(
        long id,
        String slackTs,
        String slackTeamId,
        @Nullable String authorSlackUserId,
        @Nullable Long authorAccountId,
        @Nullable String text,
        @Nullable Instant editedAt) {}

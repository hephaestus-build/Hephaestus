package de.tum.cit.aet.hephaestus.context.integrations.slack.connections.credential;

/** Takes what Slack says about a stored bot token. The code that calls Slack reports each answer here. */
public interface SlackTokenAnswers {
    /** Returns at once and never throws, because the caller can hold locks that a removal needs. */
    void answered(long workspaceId, String token, SlackTokenAnswer answer);
}

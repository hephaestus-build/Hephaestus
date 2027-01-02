package de.tum.cit.aet.hephaestus.context.integrations.slack.entities.domain;

import de.tum.cit.aet.hephaestus.platform.security.CanonicalDigest;

/** These keys must be reproducible after Slack removes the original text or the user disconnects. */
public final class SlackDependencies {
    private SlackDependencies() {}

    public static String message(long workspaceId, String team, String channel, String ts) {
        return key("message", workspaceId, team).add(channel).add(ts).hex();
    }

    public static String author(long workspaceId, String team, String user) {
        return key("author", workspaceId, team).add(user).hex();
    }

    public static String account(long workspaceId, String team, long accountId) {
        return key("author.account", workspaceId, team)
                .add(Long.toString(accountId))
                .hex();
    }

    private static CanonicalDigest key(String kind, long workspaceId, String team) {
        return new CanonicalDigest()
                .add("slack")
                .add(kind)
                .add(Long.toString(workspaceId))
                .add(team);
    }
}

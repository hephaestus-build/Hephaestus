package de.tum.cit.aet.hephaestus.context.integrations.slack.queries.item;

import de.tum.cit.aet.hephaestus.context.connections.connection.ActiveConnections.MessageTeam;
import org.jspecify.annotations.Nullable;

final class SlackLinks {
    private SlackLinks() {}

    static @Nullable String channel(MessageTeam team, String channel) {
        return team.teamUrl() != null && channel.matches("[CG][A-Z0-9]{1,63}")
                ? team.teamUrl() + "archives/" + channel
                : null;
    }

    /** Slack's chat.getPermalink format keeps the root timestamp on a reply. */
    static @Nullable String message(MessageTeam team, String channel, String root, String stamp) {
        String address = channel(team, channel);
        if (address == null || !root.matches("[0-9]{1,12}\\.[0-9]{6}") || !stamp.matches("[0-9]{1,12}\\.[0-9]{6}"))
            return null;
        return address + "/p" + stamp.replace(".", "")
                + (root.equals(stamp) ? "" : "?thread_ts=" + root + "&cid=" + channel);
    }
}

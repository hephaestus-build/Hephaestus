package de.tum.cit.aet.hephaestus.context.integrations.slack.sync.sync;

import de.tum.cit.aet.hephaestus.context.connections.connection.ActiveConnections.MessageGrant;
import de.tum.cit.aet.hephaestus.context.integrations.slack.connections.messaging.SlackMessageService;
import de.tum.cit.aet.hephaestus.context.integrations.slack.connections.messaging.SlackSendException;
import java.util.HashSet;
import java.util.Set;
import java.util.function.BooleanSupplier;
import org.jspecify.annotations.Nullable;

final class SlackMemberPages {
    private static final int PAGE_SIZE = 1000;
    private static final int MAX_PAGES = 10;

    private SlackMemberPages() {}

    /**
     * The people in the channel now, or {@code null} when the run was cancelled. A failed read throws, and the channel
     * is read again next night: nobody guesses who is a member. The pages are few and do not draw on the history budget.
     */
    static @Nullable Set<String> read(
            SlackMessageService slack, MessageGrant connection, String channelId, BooleanSupplier cancelled) {
        Set<String> members = new HashSet<>();
        Set<String> cursors = new HashSet<>();
        String cursor = null;
        do {
            if (cancelled.getAsBoolean()) return null;
            var page = slack.fetchMemberPage(connection, channelId, cursor, PAGE_SIZE);
            members.addAll(page.members());
            cursor = page.nextCursor();
            if (cursor != null && (!cursors.add(cursor) || cursors.size() >= MAX_PAGES))
                throw new SlackSendException(connection.workspaceId(), channelId, "incomplete_member_list");
        } while (cursor != null);
        if (members.isEmpty()) {
            // The app is in the channel, so an empty list is no answer. Closing the first history window on it would
            // leave the whole window unread for good.
            throw new SlackSendException(connection.workspaceId(), channelId, "empty_member_list");
        }
        return members;
    }
}

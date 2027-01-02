package de.tum.cit.aet.hephaestus.context.integrations.slack.entities.thread;

import de.tum.cit.aet.hephaestus.context.connections.integrations.ItemParts.Address;
import de.tum.cit.aet.hephaestus.context.connections.integrations.PartType;
import de.tum.cit.aet.hephaestus.context.entities.items.chat.item.ThreadEvents;

/** How a reader names a Slack thread and one of its messages. */
public final class SlackThreadParts {
    public static final String KIND = ThreadEvents.THREAD.value();

    /** One message of a thread is a comment. Its key is its Slack timestamp. */
    public static Address message(String item, String stamp, String revision) {
        return Address.item(KIND, item).part(PartType.COMMENT, stamp).at(revision);
    }

    private SlackThreadParts() {}
}

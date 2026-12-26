package de.tum.cit.aet.hephaestus.delivery.action;

import org.jspecify.annotations.Nullable;

/** A deletion of the installed bot's answer stops the outbox from posting it again. */
public interface SlackAnswerDeletions {
    /** Hold all conversations before the first action. Only a running attempt reports its own end. */
    void removed(long workspaceId, String team, String channel, @Nullable String deliveryKey);
}

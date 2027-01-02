package de.tum.cit.aet.hephaestus.mentoring.conversations.together;

import de.tum.cit.aet.hephaestus.platform.persistence.events.ContentFree;
import java.util.UUID;

/**
 * A message is gone from a session: the person deleted it, it could have read a deleted one, or it reached its age.
 *
 * @param message the name of the message in the session. An answer is {@code reply:<number>}, and the session gives this
 *     name to the reply that it sends to a tool.
 */
public record SessionMessageRemoved(
        UUID id,
        long workspaceId,
        @ContentFree String session,
        @ContentFree String conversation,
        @ContentFree String message) {}

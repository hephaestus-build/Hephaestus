package de.tum.cit.aet.hephaestus.mentoring.conversations.feedback;

import de.tum.cit.aet.hephaestus.platform.persistence.events.ContentFree;
import java.util.UUID;

/**
 * A comment on shared work can show words that Hephaestus may no longer keep, or rest on them: those of a person who is
 * being erased, or a source that it forgets. It must go, also when it tells somebody else. Publish it in the transaction that learns of the comment.
 *
 * @param receipt the id of the comment in its tool
 */
public record RestingComment(
        UUID id, long workspaceId, long itemId, @ContentFree String receipt) {}

package de.tum.cit.aet.hephaestus.mentor.conversation.spi;

import java.util.UUID;

/** What became of a post to the discussion of a team review. */
public sealed interface TeamPostResult {
    record Written(UUID messageId, UUID threadId, long seq) implements TeamPostResult {}

    /** The stored message already says this. Nothing changed. */
    record AlreadyPosted(UUID messageId, UUID threadId, long seq) implements TeamPostResult {}

    /** The request, or the discussion's review feedback, belongs to a message that differs. Nothing changed. */
    record Conflict() implements TeamPostResult {}

    /** Another transaction holds what the post needs. Only {@link TeamPlacePosts#tryPost} answers this. */
    record Busy() implements TeamPostResult {}
}

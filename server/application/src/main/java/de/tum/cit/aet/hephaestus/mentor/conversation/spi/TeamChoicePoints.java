package de.tum.cit.aet.hephaestus.mentor.conversation.spi;

import java.util.Collection;
import java.util.List;
import java.util.UUID;

/**
 * The choice points that a team's discussions already offered (V50): a choice point is never offered twice for the same
 * problem on an item. A message keeps its choice's practice and problem identity after its redaction, and goes with its
 * review.
 */
public interface TeamChoicePoints {
    /**
     * Every choice point of the team's messages on the threads of these reviews, also of redacted messages: distinct,
     * in no fixed order. The caller passes every review of the item; the conversation module does not read reviews. It
     * takes no lock.
     */
    List<Point> earlier(long workspaceId, UUID teamId, Collection<UUID> reviewIds);

    /** A choice point: the practice and the identity of the problem that it offered a choice about. */
    record Point(long practiceId, String problemIdentity) {}
}

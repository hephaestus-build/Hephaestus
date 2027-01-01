package de.tum.cit.aet.hephaestus.context.entities.items.scm.domain.stored;

import org.jspecify.annotations.Nullable;

/**
 * How much of a discussion is stored.
 *
 * @param limitation the reason that a record of the discussion is partial, a code of {@code ScmDiscussionSource} or of
 *     {@code ScmCapturedWork}; null when it is stored whole
 * @param readNow whether a new read can complete it. False also for a gap that a read would find again
 */
public record StoredDiscussion(@Nullable String limitation, boolean readNow) {
    public static final StoredDiscussion WHOLE = new StoredDiscussion(null, false);
}

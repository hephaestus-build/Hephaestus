package de.tum.cit.aet.hephaestus.mentoring.conversations.feedback;

import de.tum.cit.aet.hephaestus.context.entities.items.evidence.CitationSide;
import java.util.HashSet;
import java.util.List;
import java.util.UUID;
import org.jspecify.annotations.Nullable;

/** What Hephaestus says and does on one work item, for everyone who can read that item. */
public interface WorkContributions {

    /**
     * Joins the caller's transaction and accepts every change or none. The same key with the same content returns the
     * first answer. The same key with other content is an error.
     */
    Answer accept(Contribution contribution);

    /**
     * @param itemId the imported item, whose connection the {@code actor} names
     * @param reviewId the review behind a summary or a new note. A reply takes it from the copy that it answers.
     * @param priority orders waiting actions of different items. A retry never passes an older write of its item.
     */
    record Contribution(
            long workspaceId,
            long itemId,
            Actor actor,
            Cause cause,
            @Nullable UUID reviewId,
            String revision,
            Priority priority,
            List<Change> changes) {
        public Contribution {
            changes = List.copyOf(changes);
            if (changes.isEmpty()) throw new IllegalArgumentException("A contribution needs a change.");
            var keys = new HashSet<String>();
            for (var change : changes)
                if (change.key().isBlank() || !keys.add(change.key()))
                    throw new IllegalArgumentException("Each change needs its own key.");
        }
    }

    enum Priority {
        /** A person waits for this answer. */
        PERSON,
        /** Work that is open now. */
        CURRENT,
        OTHER
    }

    record Actor(long connectionId, String providerAccountId) {}

    enum Cause {
        REVIEW,
        REPLY,
        NEW_REVISION
    }

    /** A change keeps its key over retries and new plans. A new key is a new intended change. */
    sealed interface Change {
        String key();
    }

    record Say(String key, Place place, String body, List<Source> support) implements Change {
        public Say {
            support = List.copyOf(support);
            if (body.isBlank()) throw new IllegalArgumentException("A copy needs its words.");
            if (support.isEmpty()) throw new IllegalArgumentException("A copy needs its sources.");
        }
    }

    record Remove(String key, UUID copyId) implements Change {}

    /** @param support every point that the thread names, proven repaired on the current revision */
    record Resolve(String key, UUID copyId, List<Source> support) implements Change {
        public Resolve {
            support = List.copyOf(support);
            if (support.isEmpty()) throw new IllegalArgumentException("A resolved thread needs its sources.");
        }
    }

    sealed interface Place {}

    enum Summary implements Place {
        INSTANCE
    }

    record Line(String path, int startLine, int endLine, CitationSide side) implements Place {}

    record File(String path) implements Place {}

    /** An answer in the native thread of an own copy. It never moves to another place. */
    record Reply(UUID copyId, String nativeParentRef) implements Place {}

    /**
     * What a copy rests on, also outside its own review or item. The people that a copy is about come from its stored
     * sources, so the caller names none.
     */
    sealed interface Source {}

    record Point(UUID checkId, @Nullable UUID problemId) implements Source {}

    record Comment(long itemId, String nativeRef) implements Source {}

    sealed interface Answer {}

    /** Accepted is not sent. Only {@link WorkContributionOutcomes} reports what the tool confirmed. */
    record Accepted(List<Taken> changes) implements Answer {
        public Accepted {
            changes = List.copyOf(changes);
        }
    }

    record Taken(String key, UUID copyId, boolean repeated) {}

    /** Nothing was stored. The caller makes a new plan. */
    record Replan(Reason reason) implements Answer {}

    enum Reason {
        REVISION,
        ACCESS,
        /** A source may not be used here. The answer never says which one or why. */
        SOURCES,
        DESTINATION
    }
}

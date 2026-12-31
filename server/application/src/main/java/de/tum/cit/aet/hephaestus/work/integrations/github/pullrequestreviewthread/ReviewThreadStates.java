package de.tum.cit.aet.hephaestus.work.integrations.github.pullrequestreviewthread;

import java.util.Collection;
import java.util.HashMap;
import java.util.HashSet;
import java.util.Map;
import org.jspecify.annotations.Nullable;

/** What the stored rows and the provider's event say about the resolution of a thread. */
final class ReviewThreadStates {

    /** The state that one stored row gives the thread that {@code threadRef} names. */
    record Stored(String threadRef, boolean resolved) {}

    /**
     * Whether each thread is resolved, by its ref. Two rows with one ref that disagree say nothing about the thread, so
     * it is absent.
     */
    static Map<String, Boolean> resolved(Collection<Stored> rows) {
        var states = new HashMap<String, Boolean>();
        var disputed = new HashSet<String>();
        for (var row : rows) {
            Boolean seen = states.putIfAbsent(row.threadRef(), row.resolved());
            if (seen != null && seen != row.resolved()) disputed.add(row.threadRef());
        }
        disputed.forEach(states::remove);
        return Map.copyOf(states);
    }

    /**
     * The provider id of the account that changed the thread. The event's sender says who. A resolution without a
     * sender, such as one that a GitLab sync reads, names the thread's resolver. A reopening without a sender names
     * nobody, because the stored resolver may be another person than the one who reopened it.
     */
    static @Nullable Long changedBy(boolean resolved, @Nullable Long sender, @Nullable Long resolver) {
        if (sender != null) return sender;
        return resolved ? resolver : null;
    }

    private ReviewThreadStates() {}
}

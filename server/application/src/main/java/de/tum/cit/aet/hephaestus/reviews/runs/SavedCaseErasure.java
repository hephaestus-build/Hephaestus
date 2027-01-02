package de.tum.cit.aet.hephaestus.reviews.runs;

import org.jspecify.annotations.Nullable;
import org.springframework.modulith.NamedInterface;

/** Deletes the saved cases of work that goes away, in the caller's transaction. Evaluation owns the cases. */
@NamedInterface(name = "review", propagate = false)
public interface SavedCaseErasure {
    /**
     * @param kinds the kind of the work, or null for each kind
     * @param items the items of the work, or null for each item. An empty list deletes nothing.
     */
    void erase(long workspace, @Nullable String kinds, Long @Nullable [] items);
}

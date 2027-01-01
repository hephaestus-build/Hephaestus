package de.tum.cit.aet.hephaestus.context.integrations.gitlab.entities.items.common;

import org.jspecify.annotations.Nullable;

/**
 * What a GitLab sync did with one issue or merge request that it read. A refusal is neither a skip nor a failure: the
 * caller writes nothing more about the item, does not count it as synced, and goes on with the next one.
 *
 * @param <T> the stored entity
 */
public sealed interface GitLabItemWrite<T> {

    /** The item, as its row now holds it: this write stored it, or a newer version of it was already stored. */
    @Nullable
    T item();

    /** The row holds the item. */
    record Stored<T>(T item) implements GitLabItemWrite<T> {}

    /** No public content to store. A confidential read also hides any previous public copy of the issue. */
    record Skipped<T>() implements GitLabItemWrite<T> {
        @Override
        public @Nullable T item() {
            return null;
        }
    }

    /**
     * The row at the item's number holds another item, which keeps it ({@link GitLabItemIdentity}). The read item is
     * not stored.
     */
    record HeldByAnother<T>() implements GitLabItemWrite<T> {
        @Override
        public @Nullable T item() {
            return null;
        }
    }
}

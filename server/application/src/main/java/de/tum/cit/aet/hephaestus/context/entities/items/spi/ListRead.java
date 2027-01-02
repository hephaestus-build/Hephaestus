package de.tum.cit.aet.hephaestus.context.entities.items.spi;

import java.util.List;

/**
 * What a tool answered when all pages of one list were read. Only a {@link Whole} list shows what the tool no longer
 * has, so a write that replaces or removes takes a {@code Whole}. The entries of an {@link Incomplete} one can only add.
 */
public sealed interface ListRead<T> {
    record Whole<T>(List<T> items) implements ListRead<T> {
        public Whole {
            items = List.copyOf(items);
        }
    }

    record Incomplete<T>(List<T> soFar, Stop stop) implements ListRead<T> {
        public Incomplete {
            soFar = List.copyOf(soFar);
        }
    }

    /** Why the list is not whole. */
    enum Stop {
        /** The tool says that the resource with the list is missing or that this credential may not read it. */
        NOT_VISIBLE,
        RATE_LIMITED,
        /** The tool gave no answer, or refused it, also after the repeats. */
        FAILED,
        /** The answer does not name the stored resource. Its name can now belong to another one. */
        OTHER_RESOURCE,
        /** An answer that proves nothing: no stated end, no next cursor or the same one again. */
        UNREADABLE,
        /** Every page was read, but the tool did not let us read an entry. */
        HIDDEN_ENTRY,
        CANCELLED
    }
}

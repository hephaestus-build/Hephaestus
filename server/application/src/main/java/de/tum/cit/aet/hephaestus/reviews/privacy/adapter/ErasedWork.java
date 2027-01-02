package de.tum.cit.aet.hephaestus.reviews.privacy.adapter;

import de.tum.cit.aet.hephaestus.context.connections.integrations.WorkspaceConnectionRef;
import de.tum.cit.aet.hephaestus.context.entities.items.spi.ItemKind;
import de.tum.cit.aet.hephaestus.platform.privacy.spi.PersonIdentity;
import java.util.Collection;
import java.util.List;
import org.jspecify.annotations.Nullable;

/**
 * The work of one import, a set of mirror rows or one person. A connection with no imports selects no items.
 *
 * @param kinds the exact item kind, or null for all items of the connection
 * @param sources the local source ids, or null for all that match the other filters
 * @param origin the original connection for a disconnect or adapter-local deletion
 * @param person the account that the review members and Checks are about
 * @param identities every provider account of that person, also one whose link ended
 * @param copiedPerson the identity that a trial copied, as JSON. With neither person nor identity, erase all.
 */
record ErasedWork(
        @Nullable String kinds,
        @Nullable Collection<Long> sources,
        @Nullable Long person,
        List<PersonIdentity> identities,
        @Nullable String copiedPerson,
        @Nullable WorkspaceConnectionRef origin) {
    static final ErasedWork THREADS = new ErasedWork("slack.thread", null, null, List.of(), null, null);

    static ErasedWork of(ItemKind kind, Collection<Long> sources) {
        if (kind.isDocument()) throw new IllegalArgumentException("A document needs its connection");
        return new ErasedWork(kind.value(), sources, null, List.of(), null, null);
    }

    static ErasedWork imports(WorkspaceConnectionRef origin) {
        return new ErasedWork(null, null, null, List.of(), null, origin);
    }

    static ErasedWork documents(WorkspaceConnectionRef origin, Collection<Long> sources) {
        return new ErasedWork(ItemKind.DOCUMENT, List.copyOf(sources), null, List.of(), null, origin);
    }

    /** The answers about a person are found by kind, so this cannot be a part of the work. */
    ErasedWork about(@Nullable Long account, List<PersonIdentity> identities, @Nullable String copied) {
        if (!everySource()) throw new IllegalArgumentException("The erasure of a person covers all work of a kind");
        return new ErasedWork(kinds, sources, account, List.copyOf(identities), copied, origin);
    }

    boolean personal() {
        return person != null || copiedPerson != null;
    }

    boolean everySource() {
        return origin == null && sources == null;
    }
}

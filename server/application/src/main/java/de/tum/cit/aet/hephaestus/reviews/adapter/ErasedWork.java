package de.tum.cit.aet.hephaestus.reviews.adapter;

import de.tum.cit.aet.hephaestus.connections.integrations.WorkspaceConnectionRef;
import de.tum.cit.aet.hephaestus.work.spi.ItemKind;
import java.util.Collection;
import java.util.List;
import org.jspecify.annotations.Nullable;

/**
 * The work of one import, a set of mirror rows or one person. A connection with no imports selects no items.
 *
 * @param kinds the SQL pattern of the items' kinds
 * @param sources the local source ids, or null for all that match the other filters
 * @param origin the original connection for a disconnect or adapter-local deletion
 * @param person the account that the review members and results are about
 * @param copiedPerson the identity that a trial copied, as JSON. With neither person nor identity, erase all.
 */
record ErasedWork(
        String kinds,
        @Nullable Collection<Long> sources,
        @Nullable Long person,
        @Nullable String copiedPerson,
        @Nullable WorkspaceConnectionRef origin) {
    static final ErasedWork CODE = new ErasedWork("scm.%", null, null, null, null);
    static final ErasedWork DOCUMENTS = new ErasedWork("outline.document", null, null, null, null);
    static final ErasedWork THREADS = new ErasedWork("chat.%", null, null, null, null);

    static ErasedWork of(ItemKind kind, Collection<Long> sources) {
        if (kind.isDocument()) throw new IllegalArgumentException("A document needs its connection");
        return new ErasedWork(kind.value(), sources, null, null, null);
    }

    static ErasedWork imports(WorkspaceConnectionRef origin) {
        return new ErasedWork("%", null, null, null, origin);
    }

    static ErasedWork documents(WorkspaceConnectionRef origin, Collection<Long> sources) {
        return new ErasedWork("outline.document", List.copyOf(sources), null, null, origin);
    }

    ErasedWork about(@Nullable Long account, @Nullable String copied) {
        return new ErasedWork(kinds, sources, account, copied, origin);
    }

    boolean personal() {
        return person != null || copiedPerson != null;
    }

    boolean everySource() {
        return origin == null && sources == null;
    }
}

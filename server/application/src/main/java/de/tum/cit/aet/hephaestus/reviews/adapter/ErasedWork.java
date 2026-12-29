package de.tum.cit.aet.hephaestus.reviews.adapter;

import de.tum.cit.aet.hephaestus.work.spi.ItemKind;
import java.util.Collection;
import org.jspecify.annotations.Nullable;

/**
 * The reviewed work that an erasure removes: the items of one provider family, or of one kind ({@link #of}). It can be
 * limited to the items of these sources, or to the work that is about one person.
 *
 * @param kinds the SQL pattern of the items' kinds
 * @param sources the source ids of the items; null for every item of these kinds
 * @param person the account that the review members and results are about
 * @param copiedPerson the identity that a trial copied, as JSON. With neither person nor identity, erase all.
 */
record ErasedWork(
        String kinds,
        @Nullable Collection<Long> sources,
        @Nullable Long person,
        @Nullable String copiedPerson) {
    static final ErasedWork CODE = new ErasedWork("scm.%", null, null, null);
    static final ErasedWork DOCUMENTS = new ErasedWork("docs.%", null, null, null);
    static final ErasedWork THREADS = new ErasedWork("chat.%", null, null, null);

    static ErasedWork of(ItemKind kind, Collection<Long> sources) {
        return new ErasedWork(kind.value(), sources, null, null);
    }

    ErasedWork about(@Nullable Long account, @Nullable String copied) {
        return new ErasedWork(kinds, sources, account, copied);
    }

    boolean personal() {
        return person != null || copiedPerson != null;
    }

    boolean everySource() {
        return sources == null;
    }
}

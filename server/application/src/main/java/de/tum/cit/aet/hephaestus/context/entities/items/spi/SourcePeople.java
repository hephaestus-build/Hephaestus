package de.tum.cit.aet.hephaestus.context.entities.items.spi;

import de.tum.cit.aet.hephaestus.platform.privacy.spi.PersonCopyIdentity;
import de.tum.cit.aet.hephaestus.platform.privacy.spi.PersonIdentity;
import de.tum.cit.aet.hephaestus.platform.privacy.spi.PersonScope;
import java.time.Instant;
import java.util.Collection;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.function.Supplier;

/**
 * Who the stored sources of some item kinds name. The module that holds a kind's sources answers, and each kind has one
 * holder. A holder answers each question for itself: one that names nobody by a rule says so, because an answer it left
 * out would show a removed person's source. A holder also finds the sources of a person, so that no kind can be
 * withheld for a removed person and be missing from the removal.
 */
public interface SourcePeople {
    PersonSourceScope scope();

    Set<String> itemKinds();

    /** A workspace item and the source row that names its people have different IDs. */
    interface Indexed extends SourcePeople {
        Map<ItemRef, Long> selectedSources(long workspaceId, List<ItemRef> items);
    }

    /** An adapter-local document needs a verified connection as well as a row number. */
    interface Documents extends SourcePeople {
        String tool();

        Optional<Long> documentId(ItemRef item);
    }

    /** Instance-wide source ids, selected only through verified native identities or stable user keys. */
    List<Long> sourceIds(PersonScope person);

    /**
     * A source can refuse copied words after the originals are gone. Only a source with separate consent reads the
     * copy. Before capture the supplier returns an empty optional. A copy can itself name nobody.
     */
    default boolean withholdsCopy(
            long workspaceId, Instant requestedAt, Supplier<Optional<List<PersonCopyIdentity>>> people) {
        return false;
    }

    /**
     * Native attribution on the current source, with requesting-workspace ownership checked in SQL.
     */
    List<PersonIdentity> identitiesForSource(long workspaceId, String itemKind, long sourceId);

    /** {@link #identitiesForSource} of each of {@code sourceIds}, keyed by source id; every id has an entry. */
    default Map<Long, List<PersonIdentity>> identitiesForSources(
            long workspaceId, String itemKind, Collection<Long> sourceIds) {
        Map<Long, List<PersonIdentity>> identities = new LinkedHashMap<>();
        for (long sourceId : sourceIds) identities.put(sourceId, identitiesForSource(workspaceId, itemKind, sourceId));
        return identities;
    }

    /**
     * The accounts that each of {@code sourceIds} names directly, keyed by source id; a source that names none has no
     * entry. A restriction can also hold an account (its erasure runs, or the account was deleted), so a source that
     * records an account must name it here as well as its identities.
     */
    Map<Long, Set<Long>> accountsForSources(long workspaceId, String itemKind, Collection<Long> sourceIds);

    /**
     * The sources among {@code sourceIds} whose author an erasure took off them, with the same workspace check as
     * {@link #identitiesForSource}. Such a source names that person no more, so {@link #identitiesForSources} cannot
     * tell that it is an erased person's work.
     */
    Set<Long> sourcesOfErasedAuthors(long workspaceId, String itemKind, Collection<Long> sourceIds);
}

package de.tum.cit.aet.hephaestus.accounts.privacy.spi;

import java.util.Collection;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

/** Provider-owned exact attribution, shared by preview source closure and processing admission. */
public interface PersonSourceIdentityContributor {
    PersonSourceScope scope();

    Set<String> itemKinds();

    /**
     * Instance-wide source ids, selected only through verified native identities or stable user
     * keys.
     */
    List<Long> sourceIds(PersonScope person);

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
     * records an account must name it here as well as its identities. None by default: a provider source names people
     * only by native identity.
     */
    default Map<Long, Set<Long>> accountsForSources(long workspaceId, String itemKind, Collection<Long> sourceIds) {
        return Map.of();
    }

    /**
     * The sources among {@code sourceIds} whose author an erasure took off them, with the same workspace check as
     * {@link #identitiesForSource}. Such a source names that person no more, so {@link #identitiesForSources} cannot
     * tell that it is an erased person's work. None by default: a source that keeps its author names them there.
     */
    default Set<Long> sourcesOfErasedAuthors(long workspaceId, String itemKind, Collection<Long> sourceIds) {
        return Set.of();
    }
}

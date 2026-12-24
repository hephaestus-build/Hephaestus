package de.tum.cit.aet.hephaestus.agentruns.spi;

import com.fasterxml.jackson.annotation.JsonSetter;
import com.fasterxml.jackson.annotation.Nulls;
import de.tum.cit.aet.hephaestus.accounts.privacy.spi.PersonCopyIdentity;
import java.util.List;
import java.util.UUID;

/** @param copiedIdentities each person once, also when the entries of several copies name them */
public record HistoryCustody(
        boolean complete,
        @JsonSetter(nulls = Nulls.AS_EMPTY) boolean refused,
        List<PersonCopyIdentity> copiedIdentities,
        List<Long> repositoryIds,
        List<UUID> sourceJobIds) {
    public HistoryCustody {
        complete = complete && !refused;
        // A record that is not complete cannot tell that the copy only names a person.
        copiedIdentities = PersonCopyIdentity.eachOnce(
                complete
                        ? copiedIdentities
                        : copiedIdentities.stream()
                                .map(PersonCopyIdentity::withWords)
                                .toList());
        repositoryIds = List.copyOf(repositoryIds);
        sourceJobIds = List.copyOf(sourceJobIds);
    }

    /**
     * Whether the record says of each of its people whether they made the change. One from before this fact, or without
     * anybody, does not.
     */
    public boolean tellsWhoMadeTheChange() {
        return !copiedIdentities.isEmpty()
                && copiedIdentities.stream().noneMatch(person -> person.madeChange() == null);
    }
}

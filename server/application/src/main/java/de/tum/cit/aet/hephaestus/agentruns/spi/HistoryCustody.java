package de.tum.cit.aet.hephaestus.agentruns.spi;

import com.fasterxml.jackson.annotation.JsonSetter;
import com.fasterxml.jackson.annotation.Nulls;
import de.tum.cit.aet.hephaestus.accounts.privacy.spi.PersonCopyIdentity;
import java.util.Collection;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.UUID;
import java.util.stream.Stream;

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

    /**
     * Each record of one copy once. Records that differ only in what they say about a person are one record: a server of
     * the previous release writes the same people again without the facts that it does not know.
     */
    public static List<HistoryCustody> eachOnce(Collection<HistoryCustody> records) {
        var once = new LinkedHashMap<HistoryCustody, HistoryCustody>();
        records.forEach(each -> once.merge(
                each.of(each.copiedIdentities.stream()
                        .map(PersonCopyIdentity::person)
                        .toList()),
                each,
                (first, second) ->
                        first.of(Stream.concat(first.copiedIdentities.stream(), second.copiedIdentities.stream())
                                .toList())));
        return List.copyOf(once.values());
    }

    private HistoryCustody of(List<PersonCopyIdentity> people) {
        return new HistoryCustody(complete, refused, people, repositoryIds, sourceJobIds);
    }
}

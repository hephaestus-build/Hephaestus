package de.tum.cit.aet.hephaestus.agentruns.spi;

import com.fasterxml.jackson.annotation.JsonSetter;
import com.fasterxml.jackson.annotation.Nulls;
import de.tum.cit.aet.hephaestus.accounts.privacy.spi.PersonCopyIdentity;
import java.util.List;
import java.util.UUID;

public record HistoryCustody(
        boolean complete,
        @JsonSetter(nulls = Nulls.AS_EMPTY) boolean refused,
        List<PersonCopyIdentity> copiedIdentities,
        List<Long> repositoryIds,
        List<UUID> sourceJobIds) {
    public HistoryCustody {
        complete = complete && !refused;
        // A record that is not complete cannot tell that the copy only names a person.
        copiedIdentities = complete
                ? List.copyOf(copiedIdentities)
                : copiedIdentities.stream()
                        .map(PersonCopyIdentity::withWords)
                        .distinct()
                        .toList();
        repositoryIds = List.copyOf(repositoryIds);
        sourceJobIds = List.copyOf(sourceJobIds);
    }
}

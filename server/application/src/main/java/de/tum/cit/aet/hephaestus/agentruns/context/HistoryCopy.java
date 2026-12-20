package de.tum.cit.aet.hephaestus.agentruns.context;

import de.tum.cit.aet.hephaestus.accounts.privacy.spi.PersonCopyIdentity;
import java.util.List;
import java.util.UUID;
import org.springframework.modulith.NamedInterface;

/** Exact retained custody supplied by the owner before history words cross a runtime boundary. */
@NamedInterface(name = "history", propagate = false)
public record HistoryCopy(
        boolean complete, List<PersonCopyIdentity> identities, List<Long> repositories, List<UUID> sourceJobs) {
    public HistoryCopy {
        identities = List.copyOf(identities);
        repositories = List.copyOf(repositories);
        sourceJobs = List.copyOf(sourceJobs);
    }
}

package de.tum.cit.aet.hephaestus.context.entities.items.spi;

import java.util.List;
import java.util.Set;

/** Repository ids and names used when finding the work of a person. */
public interface CommitRecords {
    Set<Long> findStoredRepositories(Long[] ids);

    Set<Long> findUnlinkedRepositories(Long[] ids);

    Set<Long> findCommitRepositories(Long[] users);

    List<String> names(Long[] users);
}

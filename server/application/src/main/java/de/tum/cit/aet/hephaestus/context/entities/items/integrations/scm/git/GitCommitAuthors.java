package de.tum.cit.aet.hephaestus.context.entities.items.integrations.scm.git;

import de.tum.cit.aet.hephaestus.context.entities.items.spi.RepositoryKey;
import de.tum.cit.aet.hephaestus.context.integrations.git.entities.CommitDetails;
import de.tum.cit.aet.hephaestus.platform.privacy.spi.PersonIdentity;
import java.util.List;
import java.util.Map;
import java.util.Set;

/** The writers the host identified for the commits of a read. */
public interface GitCommitAuthors {
    record Authors(PersonIdentity primary, Set<PersonIdentity> all) {}

    Map<String, Authors> authors(RepositoryKey key, List<CommitDetails> commits);
}

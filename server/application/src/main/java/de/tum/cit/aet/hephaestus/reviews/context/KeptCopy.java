package de.tum.cit.aet.hephaestus.reviews.context;

import de.tum.cit.aet.hephaestus.accounts.privacy.spi.PersonCopyIdentity;
import java.util.List;
import java.util.Set;
import java.util.UUID;

/**
 * The current copy of a job, as its receipt vouches for it now.
 *
 * @param writers the people whose words or changes the copy holds
 * @param practices the practices of the job whose assignment names this copy
 */
public record KeptCopy(UUID id, CopyContents contents, List<PersonCopyIdentity> writers, Set<Long> practices) {
    public KeptCopy {
        writers = List.copyOf(writers);
        practices = Set.copyOf(practices);
    }
}

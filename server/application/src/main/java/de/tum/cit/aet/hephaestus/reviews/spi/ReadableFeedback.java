package de.tum.cit.aet.hephaestus.reviews.spi;

import java.util.Collection;
import java.util.Set;
import java.util.UUID;

/** Which stored feedback a person may still read. */
public interface ReadableFeedback {
    /** Of {@code feedbackIds}, the feedback on the practice page or the work whose words this person may read now. */
    Set<UUID> readable(long workspaceId, long accountId, Collection<UUID> feedbackIds);
}

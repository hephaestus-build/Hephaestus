package de.tum.cit.aet.hephaestus.reviews.review;

import de.tum.cit.aet.hephaestus.accounts.privacy.spi.PersonCopyIdentity;
import java.util.Collection;
import java.util.List;
import java.util.UUID;
import org.springframework.modulith.NamedInterface;

/** The assignments whose job receipts can name people for a feedback copy record. */
@NamedInterface(name = "review", propagate = false)
public interface CopyAssignments {
    /** In practice id order, then item id order. */
    List<CopyAssignment> own(long workspaceId, UUID reviewId);

    /** In review id order, then practice id and item id order. */
    List<CopyAssignment> cited(long workspaceId, Collection<UUID> resultIds);

    /** Everyone whom a stored result of the workspace copied. */
    List<PersonCopyIdentity> peopleOfResults(long workspaceId);
}

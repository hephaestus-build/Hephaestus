package de.tum.cit.aet.hephaestus.reviews.result;

import de.tum.cit.aet.hephaestus.reviews.model.DeliveryResult;
import de.tum.cit.aet.hephaestus.work.evidence.SourceUsePurpose;
import java.util.Collection;
import java.util.Set;
import java.util.UUID;

/** The reads that a new delivery of feedback makes on the results that it rests on. */
public interface DeliveryReads {
    /**
     * The ids of the results that a new delivery may send for the purpose. The proof is the one that
     * {@link de.tum.cit.aet.hephaestus.reviews.spi.EvidenceAuthorization#permitsForNewDelivery} applies to full
     * records. Only the first value of each id counts, and a value without an id is never permitted.
     *
     * @return the permitted result ids; never null, possibly empty
     */
    Set<UUID> permitted(long workspaceId, Collection<DeliveryResult> results, SourceUsePurpose purpose);
}

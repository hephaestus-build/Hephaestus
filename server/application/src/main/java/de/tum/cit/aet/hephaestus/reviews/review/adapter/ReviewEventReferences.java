package de.tum.cit.aet.hephaestus.reviews.review.adapter;

import de.tum.cit.aet.hephaestus.context.entities.items.contract.ReferencedEvents;
import de.tum.cit.aet.hephaestus.reviews.review.model.Review;
import java.util.Set;
import java.util.UUID;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.Repository;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

/** Event retention runs on a server even when it starts no reviews. */
@Transactional(readOnly = true)
interface ReviewEventReferences extends Repository<Review, UUID>, ReferencedEvents {
    @Override
    @Transactional(propagation = Propagation.MANDATORY)
    @Query("SELECT DISTINCT r.eventId FROM Review r WHERE r.workspaceId = :workspaceId AND r.eventId IN :eventIds")
    Set<UUID> referenced(long workspaceId, Set<UUID> eventIds);
}

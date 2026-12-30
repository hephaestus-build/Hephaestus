package de.tum.cit.aet.hephaestus.reviews.spi;

import de.tum.cit.aet.hephaestus.workspaces.contract.DataHandlingTier;
import java.time.Instant;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;

public interface AcceptedResultAccess {
    record Receipt(Instant recordedAt, String audience, UUID runId) {}

    /** Recheck a notification before a Mentor learns its ids. Never return the result text here. */
    Optional<Receipt> current(ResultAccepted event);

    /** Check the bound board's result and keep its authorization through this operation. */
    Set<DataHandlingTier> holdBoard(ResultAccepted event);
}

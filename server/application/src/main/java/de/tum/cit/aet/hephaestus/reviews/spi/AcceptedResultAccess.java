package de.tum.cit.aet.hephaestus.reviews.spi;

import de.tum.cit.aet.hephaestus.workspaces.contract.DataHandlingTier;
import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;

public interface AcceptedResultAccess {
    record Receipt(Instant recordedAt, String audience, UUID runId) {}

    /** The closed targets own the list. These references grant no right to read or send the results. */
    record Seal(long itemId, String revision, Instant completedAt, List<UUID> results) {
        public Seal {
            results = List.copyOf(results);
        }
    }

    Optional<Seal> sealed(ReviewCompleted event);

    /** Recheck a notification before a Mentor learns its ids. Never return the result text here. */
    Optional<Receipt> current(ResultAccepted event);

    /** Check the bound board's result and keep its authorization through this operation. */
    Set<DataHandlingTier> holdBoard(ResultAccepted event);
}

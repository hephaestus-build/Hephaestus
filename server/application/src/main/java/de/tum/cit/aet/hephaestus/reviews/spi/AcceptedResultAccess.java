package de.tum.cit.aet.hephaestus.reviews.spi;

import java.time.Instant;
import java.util.Optional;

public interface AcceptedResultAccess {
    record Receipt(Instant recordedAt, String audience) {}

    /** Recheck a notification before a Mentor learns its ids. Never return the result text here. */
    Optional<Receipt> current(ResultAccepted event);
}

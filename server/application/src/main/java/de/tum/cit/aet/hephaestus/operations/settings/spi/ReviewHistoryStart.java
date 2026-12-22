package de.tum.cit.aet.hephaestus.operations.settings.spi;

import java.time.Instant;

/**
 * From when a review's results and feedback are context for a later review. An earlier review can name people on its
 * records whose words it did not copy, and a review that reads a record names its people again. So a later review
 * reads none of them. Every other reader still finds them: an erasure, a withdrawal, a replacement, and the developer
 * themselves.
 */
public interface ReviewHistoryStart {
    /** Reviews created before this time are no context; {@link Instant#EPOCH} when every review is. */
    Instant reviewHistoryStart();
}

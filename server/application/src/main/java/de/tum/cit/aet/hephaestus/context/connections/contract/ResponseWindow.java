package de.tum.cit.aet.hephaestus.context.connections.contract;

import java.time.Instant;
import org.jspecify.annotations.Nullable;

/** Whether Hephaestus can still respond to work that a sync found. */
@FunctionalInterface
public interface ResponseWindow {
    /**
     * True if the current delivery is late, or the provider gives no date or a date outside the response window.
     *
     * @param actedAt when the work happened at the provider
     */
    boolean isTooLateToRespond(@Nullable Instant actedAt);
}

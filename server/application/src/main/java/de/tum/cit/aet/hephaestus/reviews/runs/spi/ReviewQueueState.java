package de.tum.cit.aet.hephaestus.reviews.runs.spi;

/**
 * Where a review stands in the queue now, as the queue counts it: waiting or running.
 */
public enum ReviewQueueState {
    WAITING,
    RUNNING;
}

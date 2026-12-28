package de.tum.cit.aet.hephaestus.practices.spi;

/** Whether the current member can still read feedback they received on this practice. */
public interface DeliveredPracticeFeedback {
    boolean canRead(long workspaceId, long practiceId);
}

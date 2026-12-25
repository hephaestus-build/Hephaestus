package de.tum.cit.aet.hephaestus.delivery.spi;

/** Whether an answer on an item can still go out. */
public interface WorkDeliveryTarget {
    /** False when the work was deleted, and when the workspace does not monitor its repository. */
    boolean isReachable(long workspaceId, long itemId);
}

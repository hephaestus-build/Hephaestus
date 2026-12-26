package de.tum.cit.aet.hephaestus.delivery.action;

/**
 * What {@link AgentActions#withdraw} found in all actions of the lane, also the ended ones. An action that retention
 * deleted does not count. Only {@link #NOT_SENT} says that none of them reached the provider.
 */
public enum Withdrawal {
    /** Nothing was sent, and nothing will be. */
    NOT_SENT,
    /** An attempt runs that has not started its write. After the withdrawal commits, it cannot start it. */
    WILL_STOP,
    /** A write may have started, now or earlier. What it may have left at the provider has to be taken back there. */
    MAY_HAVE_BEEN_SENT
}

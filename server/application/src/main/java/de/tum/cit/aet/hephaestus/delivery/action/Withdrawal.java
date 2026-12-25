package de.tum.cit.aet.hephaestus.delivery.action;

/** What {@link AgentActions#withdraw} found. Only {@link #NOT_SENT} says that nothing reached the provider. */
public enum Withdrawal {
    /** Nothing was sent, and nothing will be. */
    NOT_SENT,
    /**
     * An attempt runs that has not started its write, and it is told not to start it. It can have set its mark in the
     * same moment, so this is no promise.
     */
    WILL_STOP,
    /** A write started, now or earlier. What it may have left at the provider has to be taken back there. */
    MAY_HAVE_BEEN_SENT
}

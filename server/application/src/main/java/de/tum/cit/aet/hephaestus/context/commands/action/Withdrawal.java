package de.tum.cit.aet.hephaestus.context.commands.action;

/**
 * What {@link AgentActions#withdraw} found in all actions of the lane that the database has, also the ended ones. Only
 * {@link #MAY_HAVE_BEEN_SENT} says that something may be at the provider. {@code docs/contributor/outbox.mdx} names the
 * sends that the answer does not count.
 */
public enum Withdrawal {
    /** No action of the lane may have written, and none of them will write. */
    NOT_SENT,
    /** An attempt runs that has not started its write. After the withdrawal commits, it cannot start it. */
    WILL_STOP,
    /** A write may have started, now or earlier. What it may have left at the provider has to be taken back there. */
    MAY_HAVE_BEEN_SENT
}

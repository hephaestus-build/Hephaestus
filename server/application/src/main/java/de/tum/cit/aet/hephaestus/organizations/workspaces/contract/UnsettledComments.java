package de.tum.cit.aet.hephaestus.organizations.workspaces.contract;

/**
 * The comments of Hephaestus that may be on the work although the tool never confirmed them. Such a comment does not
 * stop the erasure of a workspace: a closed workspace has nobody who could say whether it is there. The erasure closes
 * the workspace first, so nothing starts to send, asks the tool one time, and then deletes what it knows.
 */
public interface UnsettledComments {
    /** Asks the tool about each comment one time, if its connection still permits it. No transaction is open. */
    default void lookOnce(long workspaceId) {}

    /** How many stay unsettled. The purge asks while it holds the workspace, before it deletes them. */
    int count(long workspaceId);
}

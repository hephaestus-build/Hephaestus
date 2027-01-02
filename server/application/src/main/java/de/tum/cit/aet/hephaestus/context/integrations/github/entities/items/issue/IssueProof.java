package de.tum.cit.aet.hephaestus.context.integrations.github.entities.items.issue;

/**
 * What the tool answers about its issues, or about its pull requests, to the access that also read the list. An answer
 * that says nothing is an exception.
 */
public interface IssueProof {
    /** Whether it shows the stored repository at its stored name, and the access has the role for every item in it. */
    boolean showsRepository();

    /** Whether it says that the item does not exist. An answer that can have another reason is {@code false}. */
    boolean isGone(StoredIssue item);

    /** A failure of the access itself can stop all remaining probes, including the final repository check. */
    default void rethrowIfStopped(RuntimeException failure) {}
}

package de.tum.cit.aet.hephaestus.context.entities.items.scm.domain.user;

/**
 * Learns that a GitHub or GitLab person's mirror profile or membership may have been written (#6185). It names
 * nobody: the restricted-identity sweep it wakes reads every erased identity.
 */
public interface ScmPersonWriteListener {
    /** A transaction that a writer admitted has committed, or a writer with no transaction was admitted. */
    void writeAdmitted();
}

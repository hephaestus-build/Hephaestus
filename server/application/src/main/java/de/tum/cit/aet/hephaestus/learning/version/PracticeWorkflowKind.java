package de.tum.cit.aet.hephaestus.learning.version;

/** What checks the work for one practice version. */
public enum PracticeWorkflowKind {
    /** Hephaestus follows the instructions of the practice. */
    STANDARD,
    /** Hephaestus runs a workflow package of the workspace. */
    PACKAGE,
    /** People review. */
    MANUAL,
    /** Nobody reviews. The practice is a guide. */
    GUIDE
}

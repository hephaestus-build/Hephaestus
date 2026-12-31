package de.tum.cit.aet.hephaestus.ai.runtime;

/** The owner of the text runs that a workspace pays for. */
public interface WorkspaceTexts {
    /** The owner for the runs of one workspace. */
    TextCallbacks of(long workspace);
}

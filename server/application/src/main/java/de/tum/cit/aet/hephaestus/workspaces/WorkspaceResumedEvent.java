package de.tum.cit.aet.hephaestus.workspaces;

/** An admin's pause of the workspace ended. It is published inside the transaction that resumes the workspace. */
record WorkspaceResumedEvent(long workspaceId) {}

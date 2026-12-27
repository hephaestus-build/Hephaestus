package de.tum.cit.aet.hephaestus.workspaces;

import org.springframework.modulith.NamedInterface;

/** An admin's pause of the workspace ended. It is published inside the transaction that resumes the workspace. */
@NamedInterface(name = "events", propagate = false)
public record WorkspaceResumedEvent(long workspaceId) {}

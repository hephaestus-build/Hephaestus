package de.tum.cit.aet.hephaestus.workspaces;

/** An admin's pause of the workspace ended. It is published inside the transaction that resumes the workspace. */
@org.springframework.modulith.NamedInterface(name = "events", propagate = false)
public record WorkspaceResumedEvent(long workspaceId) {}

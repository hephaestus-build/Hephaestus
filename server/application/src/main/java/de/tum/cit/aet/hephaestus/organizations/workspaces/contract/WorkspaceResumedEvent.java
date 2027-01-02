package de.tum.cit.aet.hephaestus.organizations.workspaces.contract;

/** An admin's pause of the workspace ended. It is published inside the transaction that resumes the workspace. */
public record WorkspaceResumedEvent(long workspaceId) {}

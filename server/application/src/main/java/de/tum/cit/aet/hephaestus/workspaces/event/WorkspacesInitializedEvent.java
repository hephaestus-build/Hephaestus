package de.tum.cit.aet.hephaestus.workspaces.event;

/**
 * Signals that workspace entities exist in the database and installation-level provider inbox
 * consumers (in {@code work.scm.sync}) may start processing webhook events.
 *
 * <p>Lives in {@code workspaces.event} as a deliberate dependency-inversion: workspace publishes,
 * work.scm listens, because Workspaces may not depend on Work.
 *
 * @param workspaceCount number of workspaces that were initialized
 */
public record WorkspacesInitializedEvent(int workspaceCount) {}

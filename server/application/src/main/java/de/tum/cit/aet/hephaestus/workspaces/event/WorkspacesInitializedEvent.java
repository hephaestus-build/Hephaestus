package de.tum.cit.aet.hephaestus.workspaces.event;

/**
 * Signals that workspace entities exist in the database and installation-level provider inbox
 * consumers (in {@code work.scm.sync}) may start processing webhook events.
 *
 * <p>Lives in {@code workspaces.event} as a deliberate dependency-inversion: workspace publishes,
 * work.scm listens. Putting the event in either feature module forms a cycle with the
 * other, because {@code workspace.adapter} already implements {@code work.spi.*}.
 *
 * @param workspaceCount number of workspaces that were initialized
 */
public record WorkspacesInitializedEvent(int workspaceCount) {}

/**
 * Workspace lifecycle SPIs. Feature modules provide guards for unsafe deletion and
 * contributors that erase their workspace-scoped data.
 *
 * <p>For lifecycle events, see {@link de.tum.cit.aet.hephaestus.workspaces.contract.WorkspaceCreatedEvent} and
 * {@link de.tum.cit.aet.hephaestus.workspaces.contract.WorkspaceResumedEvent}.
 */
@org.springframework.modulith.NamedInterface("spi")
@org.jspecify.annotations.NullMarked
package de.tum.cit.aet.hephaestus.workspaces.spi;

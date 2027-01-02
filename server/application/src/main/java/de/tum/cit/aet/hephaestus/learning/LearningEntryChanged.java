package de.tum.cit.aet.hephaestus.learning;

import org.springframework.modulith.NamedInterface;

/**
 * An entry has other words in use, or another state. It is sent inside the transaction of the change, which holds the
 * lock of the workspace, so what follows from it commits or fails with the change.
 */
@NamedInterface(name = "entries", propagate = false)
public record LearningEntryChanged(long workspaceId, long entryId) {}

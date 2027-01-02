package de.tum.cit.aet.hephaestus.learning;

import org.springframework.modulith.NamedInterface;

/**
 * An admin changed an entry that the workspace had: its words in use, its state, its links or its look, or they decided on
 * a newer text of the catalog. A new entry sends nothing. It is sent inside the transaction of the change, which holds the
 * lock of the workspace, so what follows from it commits or fails with the change.
 */
@NamedInterface(name = "entries", propagate = false)
public record LearningEntryChanged(long workspaceId, long entryId) {}

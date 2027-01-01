package de.tum.cit.aet.hephaestus.context.evidence;

import java.time.Instant;
import java.util.UUID;

/**
 * What a person wrote in this workspace ends. It is published when the erasure of the person is admitted, also when the
 * erasure then waits or stops, and again after the last source is erased. A reader that kept such words outside the
 * database has to end them.
 *
 * @param since when the first of this work was there, so no earlier word can repeat it
 */
public record PersonWorkErased(UUID id, long workspaceId, Instant since) {}

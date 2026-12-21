package de.tum.cit.aet.hephaestus.reviews.result;

import java.util.UUID;
import org.springframework.modulith.NamedInterface;

/** The seal wrote problem lineage rows for a result. The event publication registry delivers it after the commit. */
@NamedInterface(name = "result", propagate = false)
public record ProblemLineageRecorded(long workspaceId, UUID resultId) {}

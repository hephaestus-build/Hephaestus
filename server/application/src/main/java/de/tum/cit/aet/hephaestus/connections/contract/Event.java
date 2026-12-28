package de.tum.cit.aet.hephaestus.connections.contract;

import java.time.Instant;
import org.jspecify.annotations.Nullable;

/** A delivery to one workspace, or an installation delivery without a workspace. */
public record Event(String tool, String name, @Nullable Long workspaceId, Instant receivedAt, String content) {}

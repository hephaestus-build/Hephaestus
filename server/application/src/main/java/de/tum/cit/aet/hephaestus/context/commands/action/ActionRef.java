package de.tum.cit.aet.hephaestus.context.commands.action;

import java.util.UUID;
import org.jspecify.annotations.Nullable;

/** Which action it is. These values never change. */
public record ActionRef(UUID id, @Nullable Long workspaceId, ActionKind kind, String idempotencyKey) {}

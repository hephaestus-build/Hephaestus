package de.tum.cit.aet.hephaestus.context.sync.inbox;

import jakarta.validation.constraints.NotNull;

/** Closes a failed event that nobody will replay. */
public record CloseFailedEventDTO(@NotNull FailedEventCloseReason reason) {}

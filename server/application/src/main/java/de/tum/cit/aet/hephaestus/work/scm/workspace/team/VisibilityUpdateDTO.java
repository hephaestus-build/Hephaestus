package de.tum.cit.aet.hephaestus.work.scm.workspace.team;

import jakarta.validation.constraints.NotNull;

/** Whether a team is hidden from workspace activity. */
public record VisibilityUpdateDTO(@NotNull Boolean hidden) {}

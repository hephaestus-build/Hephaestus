package de.tum.cit.aet.hephaestus.reviews.runs.host.dto;

import org.jspecify.annotations.NonNull;

/** A Workflow that a member can choose for a review of a board. */
public record HostWorkflowChoiceDTO(
        @NonNull String key, @NonNull String name) {}

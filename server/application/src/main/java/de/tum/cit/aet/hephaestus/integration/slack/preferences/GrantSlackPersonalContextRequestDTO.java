package de.tum.cit.aet.hephaestus.integration.slack.preferences;

import jakarta.validation.constraints.NotNull;

/** The retention and export terms that the person read before they granted. */
public record GrantSlackPersonalContextRequestDTO(
        @NotNull(message = "termsVersion must not be null") Integer termsVersion) {}

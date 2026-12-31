package de.tum.cit.aet.hephaestus.mentoring.integrations.slack.preferences;

import jakarta.validation.constraints.NotNull;
import org.jspecify.annotations.Nullable;

/** The retention and export terms that the person read before they granted. */
public record GrantSlackPersonalContextRequestDTO(
        @NotNull(message = "termsVersion must not be null") Integer termsVersion,
        @Nullable String bindingRevision) {}

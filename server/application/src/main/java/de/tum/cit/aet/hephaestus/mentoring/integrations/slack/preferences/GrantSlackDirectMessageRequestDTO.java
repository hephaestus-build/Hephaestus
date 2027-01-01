package de.tum.cit.aet.hephaestus.mentoring.integrations.slack.preferences;

import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;

public record GrantSlackDirectMessageRequestDTO(
        @NotNull @Pattern(regexp = "[a-f0-9]{64}") String bindingRevision) {}

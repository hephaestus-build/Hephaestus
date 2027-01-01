package de.tum.cit.aet.hephaestus.operations.installation.configuration;

import de.tum.cit.aet.hephaestus.platform.runtime.RuntimeRole;
import java.util.List;
import org.jspecify.annotations.NonNull;

public record ConfigurationFactDTO(
        @NonNull String id,
        @NonNull String subject,
        @NonNull List<RuntimeRole> roles,
        @NonNull ConfigurationRequirement requirement,
        @NonNull ConfigurationStatus status,
        @NonNull String explanation,
        @NonNull String documentationUrl) {}

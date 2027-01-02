package de.tum.cit.aet.hephaestus.operations.installation.configuration;

import org.jspecify.annotations.NonNull;

public record ConfigurationFactDTO(
        @NonNull String id,
        @NonNull String subject,
        @NonNull ConfigurationRequirement requirement,
        @NonNull ConfigurationStatus status,
        @NonNull String explanation,
        @NonNull String documentationUrl) {}

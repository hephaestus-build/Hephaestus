package de.tum.cit.aet.hephaestus.mentoring.spi;

import org.jspecify.annotations.Nullable;

/** The reader and location of a live conversation. */
public record Audience(
        Transport transport,
        @Nullable Long connectionId,
        String containerId,
        @Nullable String threadRoot) {}

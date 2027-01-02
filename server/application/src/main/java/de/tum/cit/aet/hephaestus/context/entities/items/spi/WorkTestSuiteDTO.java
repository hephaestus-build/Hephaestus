package de.tum.cit.aet.hephaestus.context.entities.items.spi;

import org.jspecify.annotations.NonNull;

public record WorkTestSuiteDTO(
        @NonNull String name,
        @NonNull Integer total,
        @NonNull Integer passed,
        @NonNull Integer failed,
        @NonNull Integer skipped,
        @NonNull Integer errors) {}

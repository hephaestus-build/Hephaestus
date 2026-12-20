package de.tum.cit.aet.hephaestus.reviews.integration.core.spi;

import org.jspecify.annotations.Nullable;

public record BasisToCheck(
        int problemIndex,
        String type,
        int headCitation,
        @Nullable Integer baseCitation) {}

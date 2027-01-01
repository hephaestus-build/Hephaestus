package de.tum.cit.aet.hephaestus.learning.catalog.adoption;

import org.jspecify.annotations.NonNull;

public record CatalogGroupPracticeActionDTO(
        @NonNull String slug, @NonNull CatalogGroupPracticeAction action) {}

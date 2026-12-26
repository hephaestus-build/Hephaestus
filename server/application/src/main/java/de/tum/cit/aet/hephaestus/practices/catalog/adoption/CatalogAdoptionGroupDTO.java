package de.tum.cit.aet.hephaestus.practices.catalog.adoption;

import de.tum.cit.aet.hephaestus.practices.practice.GroupDefinition;
import org.jspecify.annotations.Nullable;

public record CatalogAdoptionGroupDTO(
        CatalogGroupDisposition disposition,
        @Nullable String slug,
        @Nullable GroupDefinition definition) {}

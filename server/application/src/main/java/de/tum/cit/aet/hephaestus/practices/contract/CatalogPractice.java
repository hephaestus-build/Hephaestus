package de.tum.cit.aet.hephaestus.practices.contract;

import org.jspecify.annotations.Nullable;

/** The current texts that a conversation can use, with figures described in words. */
public record CatalogPractice(
        String slug,
        String name,
        String criteria,
        @Nullable String whyItMatters,
        @Nullable String whatGoodLooksLike,
        @Nullable String visualDescription,
        @Nullable String guide) {}

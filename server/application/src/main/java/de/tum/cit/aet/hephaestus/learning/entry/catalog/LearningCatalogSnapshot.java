package de.tum.cit.aet.hephaestus.learning.entry.catalog;

import de.tum.cit.aet.hephaestus.learning.LearningType;
import de.tum.cit.aet.hephaestus.platform.audit.spi.ConfigAuditSnapshot;
import org.jspecify.annotations.Nullable;

/** The digests say that a text changed. They do not keep the earlier one. */
record LearningCatalogSnapshot(
        LearningType type,
        String name,
        String textDigest,
        @Nullable String baseDigest,
        boolean offered) implements ConfigAuditSnapshot {}

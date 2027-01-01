package de.tum.cit.aet.hephaestus.learning.catalog;

import de.tum.cit.aet.hephaestus.platform.audit.spi.ConfigAuditSnapshot;
import org.jspecify.annotations.Nullable;

record CatalogSnapshot(
        String slug, String definitionDigest, @Nullable String baseDigest, int position, boolean excluded)
        implements ConfigAuditSnapshot {}

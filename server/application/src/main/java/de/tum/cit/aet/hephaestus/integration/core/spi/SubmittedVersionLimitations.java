package de.tum.cit.aet.hephaestus.integration.core.spi;

import java.util.Map;

/** What the capture of a submitted version could not include, for a trial read (ADR 0165, amendment of 2026-12-06). */
public interface SubmittedVersionLimitations {
    /**
     * Each limitation code that the snapshots of {@code version} recorded, with its count summed over them, in code
     * order. Empty for an unknown version, for a version of another item, and once its content is gone. It holds no
     * team content.
     */
    Map<String, Long> limitationCounts(long workspaceId, SubmittedVersions.Ref version);
}

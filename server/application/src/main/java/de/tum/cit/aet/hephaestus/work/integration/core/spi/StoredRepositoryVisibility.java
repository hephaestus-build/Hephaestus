package de.tum.cit.aet.hephaestus.work.integration.core.spi;

import java.util.Optional;

/**
 * A repository's stored visibility and provider-stable id. Whether it counts as public on the provider also needs a recent
 * confirmation by the workspace's monitor ({@code workspace.spi.RepositoryVisibilityConfirmations}, ADR 0093 decision 13);
 * the scan export asks both (ADR 0125 decision 7).
 */
public interface StoredRepositoryVisibility {
    /**
     * @param repositoryId the repository that a {@code scm.repository} item names as its source
     */
    Optional<Stored> stored(long repositoryId);

    /** {@code publicOnProvider} is false for a private or internal repository: some people only can see it. */
    record Stored(boolean publicOnProvider, long nativeId) {}
}

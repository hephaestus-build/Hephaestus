package de.tum.cit.aet.hephaestus.work.spi;

import org.jspecify.annotations.Nullable;

/**
 * Filters which repositories should be processed during sync and webhook handling.
 * <p>
 * This interface abstracts the repository filtering logic from the work.scm module,
 * allowing the workspace module (or other host applications) to provide the actual
 * filtering implementation based on their configuration.
 * <p>
 * <b>Design rationale:</b> The work.scm module should not depend on workspace-specific
 * concepts. By using this SPI, the filtering decision is delegated to the host application
 * which knows its own configuration (e.g., {@code hephaestus.sync.filters.allowed-repositories}).
 *
 * @see de.tum.cit.aet.hephaestus.work.integrations.github.common.ProcessingContextFactory
 */
public interface RepositoryScopeFilter {
    /**
     * Check if a repository is allowed for processing.
     * <p>
     * When filtering is active, only repositories explicitly allowed by the configuration
     * will pass this check. Provider-wide exclusions can still refuse a repository
     * when allow-list filtering is inactive; callers always make this check.
     *
     * @param nameWithOwner the repository identifier in "owner/repo" format (e.g., "ls1intum/Hephaestus")
     * @param nativeId the provider's own ID, or null when the provider did not send it
     * @return true if the repository should be processed, false to skip
     */
    boolean isRepositoryAllowed(String nameWithOwner, @Nullable Long nativeId);

    /** Whether this workspace monitors the exact source repository, including its provider. */
    boolean isRepositoryMonitored(Long scopeId, Long repositoryId);

    /**
     * Whether configured allow-list filtering is active.
     * <p>
     * This controls allow-list organization admission. It does not disable
     * provider-wide exclusions or replace {@link #isRepositoryAllowed}.
     *
     * @return true when an allow-list limits the repositories
     */
    boolean isActive();
}

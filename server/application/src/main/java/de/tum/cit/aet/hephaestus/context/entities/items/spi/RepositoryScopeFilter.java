package de.tum.cit.aet.hephaestus.context.entities.items.spi;

/**
 * Which repositories a sync or a webhook may process, without the name of a tool. The list comes from
 * {@code hephaestus.sync.filters}.
 */
public interface RepositoryScopeFilter {
    /**
     * Check if a repository is allowed for processing.
     * <p>
     * When filtering is active, only repositories explicitly allowed by the configuration
     * will pass this check.
     *
     * @param nameWithOwner the repository identifier in "owner/repo" format (e.g., "ls1intum/Hephaestus")
     * @return true if the repository should be processed, false to skip
     */
    boolean isRepositoryAllowed(String nameWithOwner);

    /**
     * Whether configured allow-list filtering is active.
     * <p>
     * This controls allow-list organization admission.
     *
     * @return true when an allow-list limits the repositories
     */
    boolean isActive();
}

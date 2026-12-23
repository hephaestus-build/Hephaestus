package de.tum.cit.aet.hephaestus.workspaces.spi;

import de.tum.cit.aet.hephaestus.accounts.identity.spi.IntegrationKind;

/**
 * A repository that no workspace may monitor, whatever a provider's installation covers. The answer can change while
 * the application runs, so a caller asks each time and keeps no copy.
 */
public interface WorkspaceRepositoryExclusion {
    /** The tool that has the excluded repository. The same path in another tool is another repository. */
    IntegrationKind kind();

    /** @param nameWithOwner the repository as {@code owner/name}, in any case */
    boolean excludes(String nameWithOwner);
}

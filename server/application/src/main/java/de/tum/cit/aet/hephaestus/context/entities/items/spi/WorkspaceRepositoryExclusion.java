package de.tum.cit.aet.hephaestus.context.entities.items.spi;

import de.tum.cit.aet.hephaestus.accounts.identities.spi.IntegrationKind;
import java.util.Optional;
import org.jspecify.annotations.Nullable;

/**
 * A repository that no workspace may monitor, whatever a provider's installation covers. The answer can change while
 * the application runs, so a caller asks each time and keeps no copy.
 */
public interface WorkspaceRepositoryExclusion {
    /** The excluded repository, or empty while none is set. */
    Optional<ExcludedRepository> current();

    /**
     * @param kind the tool that has the repository. The same name or ID in another tool is another repository
     * @param serverUrl the server of that tool
     * @param nativeId the provider's own ID, which stays through a rename. Null until it is known: then only the name
     *                 tells, which can keep a repository out but never takes one away
     */
    record ExcludedRepository(
            IntegrationKind kind,
            String serverUrl,
            String nameWithOwner,
            @Nullable Long nativeId) {
        public boolean hasName(String other) {
            return nameWithOwner.equalsIgnoreCase(other);
        }

        public boolean hasId(long other) {
            return nativeId != null && nativeId == other;
        }
    }
}

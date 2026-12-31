package de.tum.cit.aet.hephaestus.work.scm.workspace;

import de.tum.cit.aet.hephaestus.connections.contract.FirstRepository;
import de.tum.cit.aet.hephaestus.connections.contract.InstalledAccount;
import java.util.List;
import java.util.Optional;
import org.jspecify.annotations.Nullable;

/** The account and the repositories of an installation for {@code ConnectedRepositories}, in the provider's own package. */
public interface InstalledRepositories {
    /** The id of the stored organization that this provider knows by its own account ID. */
    Optional<Long> organizationId(long providerId, long accountId);

    void follow(
            long installationId,
            InstalledAccount account,
            @Nullable Long workspaceId,
            boolean storesProfile,
            List<FirstRepository> repositories);
}

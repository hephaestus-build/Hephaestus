package de.tum.cit.aet.hephaestus.context.entities.items.scm.workspace;

import de.tum.cit.aet.hephaestus.context.connections.contract.FirstRepository;
import de.tum.cit.aet.hephaestus.context.connections.contract.InstalledAccount;
import java.util.List;
import java.util.Optional;
import org.jspecify.annotations.Nullable;

/** The account and the repositories of an installation for {@code ConnectedRepositories}, in the provider's own package. */
public interface InstalledRepositories {
    /** The id of the stored organization that has this immutable id at the provider. */
    Optional<Long> organizationId(long serverId, long accountId);

    void follow(
            long installationId,
            InstalledAccount account,
            @Nullable Long workspaceId,
            boolean storesProfile,
            List<FirstRepository> repositories);
}

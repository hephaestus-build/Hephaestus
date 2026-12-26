package de.tum.cit.aet.hephaestus.work.scm.workspace;

import de.tum.cit.aet.hephaestus.connections.connection.FirstRepository;
import de.tum.cit.aet.hephaestus.connections.connection.InstalledAccount;
import java.util.List;
import org.jspecify.annotations.Nullable;

/** Follows the repositories of an installation for {@code ConnectedRepositories}, in the provider's own package. */
public interface InstalledRepositories {
    void follow(
            long installationId,
            InstalledAccount account,
            @Nullable Long workspaceId,
            boolean storesProfile,
            List<FirstRepository> repositories);
}

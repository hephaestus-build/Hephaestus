package de.tum.cit.aet.hephaestus.workspaces.spi;

import de.tum.cit.aet.hephaestus.workspaces.AccountType;
import de.tum.cit.aet.hephaestus.workspaces.RepositorySelection;
import de.tum.cit.aet.hephaestus.workspaces.Workspace;
import java.util.List;
import java.util.function.LongSupplier;
import org.jspecify.annotations.Nullable;

/**
 * Creates a team workspace from values that the caller has already verified with the provider. The call joins the
 * caller's transaction, so a later failure in that transaction also undoes the workspace, its owner's membership and
 * its monitored repositories.
 */
public interface WorkspaceCreation {
    /**
     * Validates the slug, saves the workspace, makes the owner its OWNER and saves one monitored repository per entry.
     * Asks for the owner's account only after the workspace row exists.
     */
    Created create(NewWorkspace workspace, LongSupplier ownerAccount);

    /**
     * @param selection the repository selection to store, or {@code null} to keep the workspace's default
     * @param repositories the verified repositories to monitor, empty when the workspace follows its whole account
     */
    record NewWorkspace(
            String slug,
            String displayName,
            String accountLogin,
            AccountType accountType,
            @Nullable RepositorySelection selection,
            List<MonitoredRepository> repositories) {}

    /**
     * The created workspace. A caller in another module refers to it by {@code id}; {@code row} is only for handing on
     * to a service that still takes the entity, such as the one that provisions its connection.
     */
    record Created(long id, Workspace row) {}

    /** A repository by the provider's ID and path, as the provider reported them. */
    record MonitoredRepository(long nativeId, String nameWithOwner) {}
}

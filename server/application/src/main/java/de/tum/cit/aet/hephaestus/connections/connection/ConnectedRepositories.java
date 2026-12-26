package de.tum.cit.aet.hephaestus.connections.connection;

import de.tum.cit.aet.hephaestus.connections.provider.SelectedRepository;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import org.jspecify.annotations.Nullable;
import org.springframework.modulith.NamedInterface;

/**
 * Which repositories the workspaces follow. Work implements it. An ID is the one that the provider gave
 * the repository, so it names one repository only together with the source of the workspace.
 *
 * <p>Each method joins the transaction of its caller. Only {@link #follow} and {@link #followFirst} take locks.
 */
@NamedInterface(name = "spi", propagate = false)
public interface ConnectedRepositories {
    /**
     * Whether no workspace may start to follow this repository. Its name or its ID is enough. The answer can change
     * while the server runs.
     *
     * @param nativeId null while the caller has only the name
     */
    boolean isExcluded(String nameWithOwner, @Nullable Long nativeId);

    /** Also a repository that the provider reported as missing. */
    Set<Long> followedIds(long workspaceId);

    /** The names of those that the workspace follows, in order. An ID that it does not follow has no name here. */
    List<String> names(long workspaceId, Set<Long> ids);

    /** The followed repositories without those that the provider reported as missing. */
    Set<Long> reachableIds(long workspaceId);

    /**
     * The workspaces that follow the repository with exactly this name, if the instance's repository filter allows it.
     * It says nothing about their state: the caller decides whether a paused workspace counts.
     */
    List<Long> workspacesFollowing(String nameWithOwner);

    /** The id of the organization that has this immutable id at the provider, if Hephaestus stores it. */
    Optional<Long> organizationId(long providerId, long accountId);

    /**
     * Follows the first repositories of an installation, in the transaction that connected its workspace. It stores the
     * organization of the account first, so that the repositories belong to it, and binds it to the workspace unless
     * another workspace has it. The caller holds the workspace, and the connection to the installation is active.
     *
     * @param workspaceId null if no workspace is to be bound; it then only stores the organization
     * @param storesProfile whether to store the profile of the account, as for a workspace that the installation created
     */
    void follow(
            long installationId,
            InstalledAccount account,
            @Nullable Long workspaceId,
            boolean storesProfile,
            List<FirstRepository> repositories);

    /**
     * Stores what a new workspace follows, in the transaction that creates it. It locks the row of the workspace, so
     * the caller takes the row of the connection only after it.
     *
     * @param all whether the workspace follows its whole account. A sync finds those repositories
     * @param first the repositories to follow from the start, empty if {@code all}
     */
    void followFirst(long workspaceId, boolean all, List<SelectedRepository> first);
}

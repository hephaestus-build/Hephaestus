package de.tum.cit.aet.hephaestus.connections.connection;

import java.util.List;
import java.util.Set;
import org.springframework.modulith.NamedInterface;

/**
 * Which repositories the workspaces follow. Work implements it. An ID is the one that the provider gave
 * the repository, so it names one repository only together with the source of the workspace.
 *
 * <p>No method takes a lock. Each joins the transaction of its caller.
 */
@NamedInterface(name = "spi", propagate = false)
public interface ConnectedRepositories {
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
}

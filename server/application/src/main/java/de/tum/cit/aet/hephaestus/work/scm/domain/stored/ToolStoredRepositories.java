package de.tum.cit.aet.hephaestus.work.scm.domain.stored;

import java.util.Collection;
import java.util.List;
import java.util.Optional;
import org.jspecify.annotations.Nullable;

/** The repositories that one source-control tool stores, under the rules of {@link ToolStoredWork}. */
public interface ToolStoredRepositories {
    List<StoredRepository> repositories(Collection<Long> ids);

    /**
     * Keeps the repository stored until the transaction ends, so that an item can name it. It refuses at once while a
     * deletion holds the row, because the caller can hold a work row that the deletion needs.
     *
     * @return false when this tool does not store it
     */
    boolean claimForIndex(long repositoryId);

    /** The id of the repository that this provider knows by its own ID. */
    Optional<Long> repositoryId(long providerId, long nativeId);

    /**
     * Whether the workspace monitors the repository through this connection.
     *
     * @param available whether the repository must also be available now, with a current proof of its readers
     */
    boolean monitors(long workspaceId, long connectionId, long repositoryId, boolean available);

    /**
     * The workspaces that monitor the repository, or {@code workspaceId} alone if it does. Their monitors stay until the
     * transaction ends: a removal that starts later waits and then finds what this transaction indexed, and one that
     * committed before is not in the answer. It refuses at once while a removal holds a monitor, because that removal can
     * wait for a row of the caller.
     */
    List<Monitoring> claimMonitors(long repositoryId, @Nullable Long workspaceId);

    record Monitoring(long workspaceId, long connectionId) {}

    /** What the active connections of the workspace monitor, also a repository that is not available now. */
    List<Monitored> monitored(long workspaceId);

    /** @param path the path at which the workspace monitors it. The tool can have another one now */
    record Monitored(long monitorId, long connectionId, String path, StoredRepository repository) {}
}

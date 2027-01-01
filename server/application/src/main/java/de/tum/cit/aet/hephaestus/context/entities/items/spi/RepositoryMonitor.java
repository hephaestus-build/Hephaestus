package de.tum.cit.aet.hephaestus.context.entities.items.spi;

import java.time.Instant;
import java.util.List;
import org.jspecify.annotations.Nullable;

/**
 * A repository that a workspace monitors through one connection.
 *
 * @param nativeId the tool's own ID. It stays when the repository moves, and its old path can name another
 * @param generatedPaths the paths that count as generated
 * @param issuesReadAt the time up to which the sync read the issues, or null before the first read
 * @param changesReadAt the same for pull requests or merge requests
 * @param unavailableSince since when the tool reports the repository as missing
 * @param readFailed whether the last read ended with an error, and no open read continues it
 * @param historyRead whether the sync read all issues and changes from before the connection
 */
public record RepositoryMonitor(
        long id,
        long workspaceId,
        long connectionId,
        long nativeId,
        String path,
        List<String> generatedPaths,
        @Nullable Instant issuesReadAt,
        @Nullable Instant changesReadAt,
        @Nullable Instant unavailableSince,
        boolean readFailed,
        boolean historyRead) {
    public RepositoryMonitor {
        generatedPaths = List.copyOf(generatedPaths);
    }
}

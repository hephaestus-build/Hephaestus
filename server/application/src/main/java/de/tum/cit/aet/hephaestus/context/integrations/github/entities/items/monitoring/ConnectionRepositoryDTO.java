package de.tum.cit.aet.hephaestus.context.integrations.github.entities.items.monitoring;

import com.fasterxml.jackson.annotation.JsonProperty;
import de.tum.cit.aet.hephaestus.context.connections.connection.ConnectionState;
import de.tum.cit.aet.hephaestus.context.connections.connection.RecordedConnection;
import de.tum.cit.aet.hephaestus.context.entities.items.scm.workspace.SharedRepositories.SharedRepository;
import de.tum.cit.aet.hephaestus.context.integrations.github.entities.items.repository.ConnectedRepository;
import de.tum.cit.aet.hephaestus.context.integrations.github.entities.items.repository.Repository;
import io.swagger.v3.oas.annotations.media.Schema;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Set;
import org.jspecify.annotations.NonNull;
import org.jspecify.annotations.Nullable;

@Schema(description = "A repository that a GitHub connection includes")
public record ConnectionRepositoryDTO(
        @NonNull @Schema(description = "ID of the repository in GitHub")
        String nativeId,

        @Nullable @Schema(description = "ID of the repository in Hephaestus; absent until its first import")
        String repositoryId,

        @NonNull @Schema(description = "Full name, with the owner")
        String name,

        @Nullable GitHubRepositoryReading state,

        @Nullable @Schema(description = "One sentence about the state; absent if the state says enough")
        String reason,

        @Nullable
        @Schema(description = "Its issues and pull requests are read up to this time; absent until both are read once")
        Instant updatedAt,

        @Nullable
        @Schema(
                description = "When the oldest issue or pull request was created that Hephaestus stores for it."
                        + " Absent until the older issues and pull requests are imported, and if it has none")
        Instant historySince,

        @Nullable
        @Schema(description = "IDs of the other active connections of this workspace that read the repository")
        List<Long> alsoReadBy,

        @Nullable
        @Schema(
                description = "Whether Hephaestus reviews work and writes in the repository through this connection."
                        + " Of the connections that read it, exactly one does")
        Boolean acting,

        @Nullable @Schema(description = "What an admin can do with the repository now")
        List<GitHubRepositoryAction> can,

        @Nullable
        @Schema(description = "Send it back to end the repository. It changes when the repository is included again")
        String version) {

    /** Workspace administration alone permits the name and GitHub ID, even before the first import. */
    ConnectionRepositoryDTO forReader(Set<Long> readable) {
        if (repositoryId != null && readable.contains(Long.parseLong(repositoryId))) return this;
        return new ConnectionRepositoryDTO(nativeId, null, name, null, null, null, null, null, null, null, null);
    }

    /**
     * @param imported the repository in Hephaestus, or null before its first import
     * @param oldestWork when its oldest stored issue or pull request was created, or null if it has none
     * @param shared how the connections share the repository, or null if no other one reads it
     */
    static ConnectionRepositoryDTO from(
            ConnectedRepository monitor,
            @Nullable Repository imported,
            @Nullable Instant oldestWork,
            @Nullable SharedRepository shared,
            RecordedConnection connection) {
        boolean active = connection.state() == ConnectionState.ACTIVE;
        long own = connection.connectionId();
        boolean acting = active && (shared == null || Long.valueOf(own).equals(shared.actingConnectionId()));
        var can = new ArrayList<GitHubRepositoryAction>();
        if (active && !acting) can.add(GitHubRepositoryAction.ACT);
        if (active && !ConnectionRepositoryService.isChosenInGitHub(connection)) can.add(GitHubRepositoryAction.END);
        var state = GitHubRepositoryReading.of(monitor, imported);
        return new ConnectionRepositoryDTO(
                Long.toString(monitor.getNativeId()),
                imported == null ? null : Long.toString(imported.getId()),
                monitor.getNameWithOwner(),
                state,
                // The stored error can repeat an answer of GitHub, so it stays in the log of the sync.
                switch (state) {
                    case FAILED -> "Hephaestus could not read all of this repository in the last sync.";
                    case NOT_FOUND -> "GitHub does not show this repository to the connection.";
                    case IMPORTING, READING, ARCHIVED -> null;
                },
                readUpTo(monitor),
                monitor.isBackfillComplete() ? oldestWork : null,
                shared == null
                        ? List.of()
                        : shared.connectionIds().stream()
                                .filter(id -> id != own)
                                .toList(),
                acting,
                List.copyOf(can),
                version(monitor));
    }

    static String version(ConnectedRepository monitor) {
        return Long.toString(monitor.getId());
    }

    /** The older of both, so that one of them that stopped shows. */
    private static @Nullable Instant readUpTo(ConnectedRepository monitor) {
        Instant issues = monitor.getIssuesSyncedAt();
        Instant pullRequests = monitor.getPullRequestsSyncedAt();
        if (issues == null || pullRequests == null) return null;
        return issues.isBefore(pullRequests) ? issues : pullRequests;
    }

    @Schema(name = "GitHubRepositoryReading")
    public enum GitHubRepositoryReading {
        /** Its issues or pull requests were never read completely. */
        @JsonProperty("importing")
        IMPORTING,
        @JsonProperty("reading")
        READING,
        /** GitHub changes nothing in it anymore. */
        @JsonProperty("archived")
        ARCHIVED,
        @JsonProperty("failed")
        FAILED,
        @JsonProperty("not_found")
        NOT_FOUND;

        private static GitHubRepositoryReading of(ConnectedRepository monitor, @Nullable Repository imported) {
            if (monitor.getUnavailableSince() != null) return NOT_FOUND;
            if (monitor.getSyncErrorSummary() != null) return FAILED;
            if (readUpTo(monitor) == null) return IMPORTING;
            return imported != null && imported.isArchived() ? ARCHIVED : READING;
        }
    }

    @Schema(name = "GitHubRepositoryAction")
    public enum GitHubRepositoryAction {
        /** Make this connection the one that reviews and writes there. */
        @JsonProperty("act")
        ACT,
        @JsonProperty("end")
        END
    }
}

package de.tum.cit.aet.hephaestus.context.integrations.gitlab.entities.items.monitoring;

import com.fasterxml.jackson.annotation.JsonProperty;
import de.tum.cit.aet.hephaestus.context.connections.connection.ConnectionState;
import de.tum.cit.aet.hephaestus.context.connections.connection.RecordedConnection;
import de.tum.cit.aet.hephaestus.context.entities.items.scm.workspace.SharedRepositories.SharedRepository;
import de.tum.cit.aet.hephaestus.context.integrations.gitlab.entities.items.project.ConnectedProject;
import de.tum.cit.aet.hephaestus.context.integrations.gitlab.entities.items.project.Project;
import io.swagger.v3.oas.annotations.media.Schema;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import org.jspecify.annotations.NonNull;
import org.jspecify.annotations.Nullable;

@Schema(description = "A project that a GitLab connection includes, also one that is paused")
public record ConnectionProjectDTO(
        @NonNull @Schema(description = "ID of the project in GitLab")
        String nativeId,

        @Nullable @Schema(description = "ID of the project in Hephaestus; absent until its first import")
        String projectId,

        @NonNull @Schema(description = "Path with its groups")
        String path,

        @NonNull @Schema(description = "Path of the group that holds it")
        String group,

        @NonNull GitLabProjectReading state,

        @Nullable @Schema(description = "One sentence about the state; absent if the state says enough")
        String reason,

        @Nullable
        @Schema(
                description = "Its issues and merge requests are read up to this time; absent until both are read once,"
                        + " and while the project is paused")
        Instant updatedAt,

        @NonNull
        @Schema(
                description = "IDs of the other active connections of this workspace that read the project; none while"
                        + " it is paused")
        List<Long> alsoReadBy,

        @Schema(
                description =
                        "Whether Hephaestus reviews work and writes in the project through this connection. Of the"
                                + " connections that read it, exactly one does",
                requiredMode = Schema.RequiredMode.REQUIRED)
        boolean acting,

        @NonNull @Schema(description = "What an admin can do with the project now")
        List<GitLabProjectAction> can,

        @NonNull
        @Schema(
                description =
                        "Send it back to end the project. It changes when the project is paused or included again")
        String version) {

    /**
     * @param imported the project in Hephaestus, or null before its first import
     * @param shared how the connections share the project, or null if no other one reads it
     */
    static ConnectionProjectDTO from(
            ConnectedProject connected,
            @Nullable Project imported,
            @Nullable SharedRepository shared,
            RecordedConnection connection) {
        boolean active = connection.state() == ConnectionState.ACTIVE;
        long own = connection.connectionId();
        boolean acting = active && (shared == null || Long.valueOf(own).equals(shared.actingConnectionId()));
        var can = new ArrayList<GitLabProjectAction>();
        if (active && !acting) can.add(GitLabProjectAction.ACT);
        // Before the first import no work is stored that a pause would keep.
        if (active) can.add(imported == null ? GitLabProjectAction.END : GitLabProjectAction.PAUSE);
        var state = GitLabProjectReading.of(connected, imported);
        return new ConnectionProjectDTO(
                Long.toString(connected.getNativeId()),
                imported == null ? null : Long.toString(imported.getId()),
                connected.getPathWithNamespace(),
                groupOf(connected.getPathWithNamespace()),
                state,
                // The stored error can repeat an answer of GitLab, so it stays in the log of the sync.
                switch (state) {
                    case FAILED -> "Hephaestus could not read all of this project in the last sync.";
                    case NOT_FOUND -> "GitLab does not show this project to the connection.";
                    case IMPORTING, READING, PAUSED, ARCHIVED -> null;
                },
                readUpTo(connected),
                shared == null
                        ? List.of()
                        : shared.connectionIds().stream()
                                .filter(id -> id != own)
                                .toList(),
                acting,
                List.copyOf(can),
                version(connected));
    }

    static ConnectionProjectDTO paused(
            String nativeId, @Nullable String projectId, String path, String version, List<GitLabProjectAction> can) {
        return new ConnectionProjectDTO(
                nativeId,
                projectId,
                path,
                groupOf(path),
                GitLabProjectReading.PAUSED,
                null,
                null,
                List.of(),
                false,
                can,
                version);
    }

    static String version(ConnectedProject connected) {
        return Long.toString(connected.getId());
    }

    static String groupOf(String path) {
        return path.substring(0, Math.max(0, path.lastIndexOf('/')));
    }

    /** The older of both, so that one of them that stopped shows. */
    private static @Nullable Instant readUpTo(ConnectedProject connected) {
        Instant issues = connected.getIssuesSyncedAt();
        Instant mergeRequests = connected.getMergeRequestsSyncedAt();
        if (issues == null || mergeRequests == null) return null;
        return issues.isBefore(mergeRequests) ? issues : mergeRequests;
    }

    @Schema(name = "GitLabProjectReading")
    public enum GitLabProjectReading {
        /** Its issues or merge requests were never read completely. */
        @JsonProperty("importing")
        IMPORTING,
        @JsonProperty("reading")
        READING,
        /** Nothing new is read, and its work stays. */
        @JsonProperty("paused")
        PAUSED,
        /** GitLab changes nothing in it anymore. */
        @JsonProperty("archived")
        ARCHIVED,
        @JsonProperty("failed")
        FAILED,
        @JsonProperty("not_found")
        NOT_FOUND;

        private static GitLabProjectReading of(ConnectedProject connected, @Nullable Project imported) {
            if (connected.getUnavailableSince() != null) return NOT_FOUND;
            if (connected.getSyncErrorSummary() != null) return FAILED;
            if (readUpTo(connected) == null) return IMPORTING;
            return imported != null && imported.isArchived() ? ARCHIVED : READING;
        }
    }

    @Schema(name = "GitLabProjectAction")
    public enum GitLabProjectAction {
        /** Make this connection the one that reviews and writes there. */
        @JsonProperty("act")
        ACT,
        @JsonProperty("pause")
        PAUSE,
        @JsonProperty("resume")
        RESUME,
        @JsonProperty("end")
        END
    }
}

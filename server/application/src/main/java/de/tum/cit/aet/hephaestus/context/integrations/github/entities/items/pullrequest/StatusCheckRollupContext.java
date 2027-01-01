package de.tum.cit.aet.hephaestus.context.integrations.github.entities.items.pullrequest;

import de.tum.cit.aet.hephaestus.context.entities.items.scm.domain.pullrequest.HeadCheckRuns;
import jakarta.persistence.Column;
import jakarta.persistence.Embeddable;
import java.time.Instant;
import java.util.Objects;
import java.util.Set;
import org.jspecify.annotations.Nullable;

/**
 * One check of a commit with the fields of GitHub's union {@code StatusCheckRollupContext}: a {@code CheckRun} has a
 * name, a {@code StatusContext} has a context. Words are in lower case.
 */
@Embeddable
record StatusCheckRollupContext(
        @Column(name = "kind", nullable = false, length = 16)
        String kind,

        @Column(name = "node_id", nullable = false, length = 256)
        String nodeId,

        @Column(name = "name", length = 200) @Nullable String name,
        @Column(name = "status", length = 40) @Nullable String status,
        @Column(name = "conclusion", length = 40) @Nullable String conclusion,
        @Column(name = "app_id") @Nullable Long appId,
        @Column(name = "app_name", length = 200) @Nullable String appName,

        @Column(name = "details_url", length = 200) @Nullable
        String detailsUrl,

        @Column(name = "started_at") @Nullable Instant startedAt,
        @Column(name = "completed_at") @Nullable Instant completedAt,
        @Column(name = "context", length = 200) @Nullable String context,
        @Column(name = "state", length = 40) @Nullable String state,
        @Column(name = "target_url", length = 200) @Nullable String targetUrl,
        @Column(name = "created_at") @Nullable Instant createdAt) {

    private static final String CHECK_RUN = "CheckRun";
    private static final String STATUS_CONTEXT = "StatusContext";
    private static final Set<String> ENDED_STATES = Set.of("success", "failure", "error");

    static StatusCheckRollupContext of(HeadCheckRuns.Run run) {
        var occurrence = Objects.requireNonNull(run.occurrence(), "GitHub names each check");
        return switch (occurrence.kind()) {
            case CHECK_RUN ->
                new StatusCheckRollupContext(
                        CHECK_RUN,
                        occurrence.nodeId(),
                        run.name(),
                        occurrence.status(),
                        occurrence.conclusion(),
                        occurrence.appId(),
                        run.group(),
                        run.url(),
                        run.startedAt(),
                        run.finishedAt(),
                        null,
                        null,
                        null,
                        null);
            case COMMIT_STATUS ->
                new StatusCheckRollupContext(
                        STATUS_CONTEXT,
                        occurrence.nodeId(),
                        null,
                        null,
                        null,
                        null,
                        null,
                        null,
                        null,
                        null,
                        run.name(),
                        occurrence.status(),
                        run.url(),
                        run.finished() ? run.finishedAt() : run.startedAt());
        };
    }

    HeadCheckRuns.Run run() {
        if (STATUS_CONTEXT.equals(kind)) {
            String word = Objects.requireNonNull(state);
            boolean ended = ENDED_STATES.contains(word);
            return new HeadCheckRuns.Run(
                    Objects.requireNonNull(context),
                    null,
                    word,
                    ended,
                    targetUrl,
                    ended ? null : createdAt,
                    ended ? createdAt : null,
                    new HeadCheckRuns.Occurrence(HeadCheckRuns.Kind.COMMIT_STATUS, nodeId, null, word, null));
        }
        String word = Objects.requireNonNull(status);
        String result = "completed".equals(word) ? conclusion : null;
        return new HeadCheckRuns.Run(
                Objects.requireNonNull(name),
                appName,
                result == null ? word : result,
                result != null,
                detailsUrl,
                startedAt,
                completedAt,
                new HeadCheckRuns.Occurrence(HeadCheckRuns.Kind.CHECK_RUN, nodeId, appId, word, conclusion));
    }
}

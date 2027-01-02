package de.tum.cit.aet.hephaestus.reviews.runs;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Index;
import jakarta.persistence.Table;
import jakarta.persistence.UniqueConstraint;
import java.time.Instant;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import lombok.Getter;
import lombok.NoArgsConstructor;
import org.hibernate.annotations.ColumnDefault;
import org.hibernate.annotations.JdbcTypeCode;
import org.hibernate.type.SqlTypes;
import org.jspecify.annotations.Nullable;
import tools.jackson.databind.JsonNode;

@Entity
@Table(
        name = "review_assignment",
        uniqueConstraints = {
            @UniqueConstraint(
                    name = "uk_review_assignment_review",
                    columnNames = {"workspace_id", "review_id", "run_id"}),
            @UniqueConstraint(
                    name = "uk_review_assignment_run",
                    columnNames = {"workspace_id", "run_id"})
        },
        indexes = {
            @Index(name = "idx_review_assignment_pending", columnList = "workspace_id,start_ack_at,queued_at"),
            @Index(name = "idx_review_assignment_earlier", columnList = "workspace_id,earlier_run_id")
        })
@Getter
@NoArgsConstructor
class ReviewRun {
    @Id
    @Column(name = "run_id")
    private UUID runId;

    @Column(name = "workspace_id", nullable = false)
    private long workspaceId;

    @Column(name = "review_id", nullable = false)
    private UUID reviewId;

    /** The run of the same workflow on the same item that this one continues. Chosen once, when the run is created. */
    @Column(name = "earlier_run_id", updatable = false)
    private @Nullable UUID earlierRunId;

    @JdbcTypeCode(SqlTypes.JSON)
    @Column(name = "workflow_version", columnDefinition = "jsonb", nullable = false)
    private JsonNode version;

    @JdbcTypeCode(SqlTypes.JSON)
    @Column(columnDefinition = "jsonb", nullable = false)
    private JsonNode dependencies;

    @Column(nullable = false)
    private Instant queuedAt;

    @Column(length = 64)
    private @Nullable String startDigest;

    /** The corrections of people that the start handed over. */
    @JdbcTypeCode(SqlTypes.ARRAY)
    private UUID @Nullable [] toldCorrectionIds;

    /** The digest of the answers that were stored, so that a repeated call changes nothing. */
    @Column(length = 64)
    private @Nullable String resultDigest;

    @Column(columnDefinition = "text")
    private @Nullable String outcome;

    @ColumnDefault("0")
    @Column(nullable = false)
    private int startAttempts;

    private @Nullable Instant startAckAt;
    private @Nullable Instant lastStartAttemptAt;
    private @Nullable Instant endedAt;
    private long lastPosition;

    /** Ordered by admission under the review lock. The step stores only the ID of its winner. */
    @JdbcTypeCode(SqlTypes.JSON)
    @Column(columnDefinition = "jsonb")
    private @Nullable JsonNode signals;

    JsonNode observe(JsonNode event, Instant admittedAt) {
        var existing = signals;
        var entries = RuntimeProtocol.object().putArray("events");
        if (existing != null) {
            for (var entry : existing) {
                if (entry.path("event").path("id").equals(event.path("id"))) {
                    RuntimeProtocol.require(event.equals(entry.path("event")), "conflict");
                    return entry;
                }
                entries.add(entry);
            }
        }
        var entry = entries.addObject().put("admitted", admittedAt.toString());
        entry.set("event", event.deepCopy());
        signals = entries;
        return entry;
    }

    ReviewRun(
            long workspace, UUID review, JsonNode version, JsonNode dependencies, @Nullable UUID earlier, Instant now) {
        this.runId = UUID.randomUUID();
        this.workspaceId = workspace;
        this.reviewId = review;
        this.version = version;
        this.dependencies = dependencies;
        this.earlierRunId = earlier;
        this.queuedAt = now;
    }

    /** Whether the run already said exactly this. It can say one result. */
    boolean said(String digest) {
        if (resultDigest == null) return false;
        RuntimeProtocol.require(digest.equals(resultDigest), "conflict");
        return true;
    }

    void say(String digest) {
        resultDigest = digest;
    }

    /** Bound before the first request leaves Java. A retry cannot replace the inputs of this run. */
    void prepare(JsonNode start) {
        RuntimeProtocol.require(endedAt == null, "stale");
        var digest = RuntimeProtocol.digest(start);
        if (startDigest == null) {
            startDigest = digest;
            toldCorrectionIds = start.at("/questions/corrections")
                    .valueStream()
                    .map(one -> UUID.fromString(RuntimeProtocol.text(one, "id")))
                    .toArray(UUID[]::new);
        } else RuntimeProtocol.require(startDigest.equals(digest), "conflict");
    }

    Set<UUID> toldCorrections() {
        return toldCorrectionIds == null ? Set.of() : Set.copyOf(List.of(toldCorrectionIds));
    }

    JsonNode admit(String digest, boolean stopped) {
        RuntimeProtocol.require(digest.matches("[0-9a-f]{64}"), "invalid");
        var answer = RuntimeProtocol.object().put("accepted", false);
        if (startDigest == null) return answer;
        RuntimeProtocol.require(digest.equals(startDigest), "conflict");
        if (outcome != null) return answer.put("outcome", outcome);
        return answer.put("accepted", !stopped && endedAt == null);
    }

    /** The Review lock serializes transport failures with acknowledgement and the first engine event. */
    boolean startRetriesExhausted() {
        if (endedAt != null || startAckAt != null) return false;
        startAttempts++;
        return startAttempts >= 5;
    }

    void acknowledge(Instant now) {
        if (startAckAt == null) startAckAt = now;
    }

    void record(long position, @Nullable String terminal, Instant now) {
        RuntimeProtocol.require(endedAt == null, "stale");
        if (position > 0) acknowledge(now);
        lastPosition = position;
        if (terminal != null) {
            outcome = terminal;
            endedAt = now;
            signals = null;
        }
    }

    boolean permits(JsonNode candidate) {
        return version.equals(candidate) || dependencies.valueStream().anyMatch(candidate::equals);
    }
}

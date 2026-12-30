package de.tum.cit.aet.hephaestus.reviews.runtime;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.IdClass;
import jakarta.persistence.Index;
import jakarta.persistence.Table;
import java.io.Serializable;
import java.util.UUID;
import lombok.Getter;
import lombok.NoArgsConstructor;
import org.hibernate.annotations.JdbcTypeCode;
import org.hibernate.type.SqlTypes;
import org.jspecify.annotations.Nullable;
import tools.jackson.databind.JsonNode;

@Entity
@Table(
        name = "run_event",
        indexes = {
            @Index(name = "idx_run_event_step", columnList = "workspace_id,step_id"),
            @Index(name = "idx_run_event_copy", columnList = "workspace_id,evidence_copy_id")
        })
@IdClass(RunEvent.Id.class)
@NoArgsConstructor
@Getter
class RunEvent {
    @jakarta.persistence.Id
    @Column(name = "workspace_id")
    private long workspaceId;

    @jakarta.persistence.Id
    @Column(name = "run_id")
    private UUID runId;

    @jakarta.persistence.Id
    private long position;

    @Column(nullable = false)
    private String digest;

    @JdbcTypeCode(SqlTypes.JSON)
    @Column(columnDefinition = "jsonb", nullable = false)
    private JsonNode event;

    private @Nullable UUID stepId;
    private @Nullable UUID evidenceCopyId;

    RunEvent(long workspaceId, UUID runId, long position, String digest, JsonNode event) {
        this.workspaceId = workspaceId;
        this.runId = runId;
        this.position = position;
        this.digest = digest;
        this.event = event;
    }

    record Id(long workspaceId, UUID runId, long position) implements Serializable {}
}

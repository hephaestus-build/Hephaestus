package de.tum.cit.aet.hephaestus.practices.version;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.IdClass;
import jakarta.persistence.Table;
import java.io.Serializable;
import java.time.Instant;
import lombok.AccessLevel;
import lombok.Getter;
import lombok.NoArgsConstructor;
import org.hibernate.annotations.Immutable;
import org.hibernate.annotations.JdbcTypeCode;
import org.hibernate.type.SqlTypes;
import org.jspecify.annotations.Nullable;
import tools.jackson.databind.JsonNode;

@Entity
@Immutable
@Table(name = "workflow_decision")
@IdClass(WorkflowDecision.Id.class)
@Getter
@NoArgsConstructor(access = AccessLevel.PROTECTED)
class WorkflowDecision {
    @jakarta.persistence.Id
    @Column(name = "workspace_id")
    private long workspaceId;

    @jakarta.persistence.Id
    @Column(name = "workflow_key", length = 64)
    private String workflowKey;

    @jakarta.persistence.Id
    private long revision;

    @Column(name = "changed_at", nullable = false)
    private Instant changedAt;

    @Column(name = "admin_id")
    private @Nullable Long adminId;

    @JdbcTypeCode(SqlTypes.JSON)
    @Column(columnDefinition = "jsonb", nullable = false)
    private JsonNode setting;

    @JdbcTypeCode(SqlTypes.JSON)
    @Column(columnDefinition = "jsonb")
    private @Nullable JsonNode adoption;

    WorkflowDecision(
            WorkflowHead head, Instant at, @Nullable Long admin, JsonNode setting, @Nullable JsonNode adoption) {
        workspaceId = head.getWorkspaceId();
        workflowKey = head.getWorkflowKey();
        revision = head.advance();
        changedAt = at;
        adminId = admin;
        this.setting = setting;
        this.adoption = adoption;
    }

    record Id(long workspaceId, String workflowKey, long revision) implements Serializable {}
}

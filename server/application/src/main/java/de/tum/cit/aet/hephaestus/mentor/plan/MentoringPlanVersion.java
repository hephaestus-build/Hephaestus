package de.tum.cit.aet.hephaestus.mentor.plan;

import jakarta.persistence.Column;
import jakarta.persistence.Embeddable;
import jakarta.persistence.EmbeddedId;
import jakarta.persistence.Entity;
import jakarta.persistence.Index;
import jakarta.persistence.Table;
import java.io.Serializable;
import java.time.Instant;
import java.util.UUID;
import lombok.AccessLevel;
import lombok.Getter;
import lombok.NoArgsConstructor;
import org.hibernate.annotations.ColumnDefault;
import org.hibernate.annotations.Immutable;
import org.hibernate.annotations.JdbcTypeCode;
import org.hibernate.type.SqlTypes;
import tools.jackson.databind.JsonNode;

/** What an admin published. The database refuses each change of it. */
@Entity
@Immutable
@Table(
        name = "mentoring_plan_version",
        indexes = @Index(name = "idx_mentoring_plan_version_plan", columnList = "plan_id, workspace_id"))
@Getter
@NoArgsConstructor(access = AccessLevel.PROTECTED)
class MentoringPlanVersion {
    /** @param number counts from 1 in each plan */
    @Embeddable
    record Id(
            @Column(name = "plan_id", nullable = false, columnDefinition = "UUID")
            UUID planId,

            @Column(name = "number", nullable = false) int number)
            implements Serializable {}

    @EmbeddedId
    private Id id;

    @Column(name = "workspace_id", nullable = false)
    private long workspaceId;

    /** A {@link PlanDocument} without problems. */
    @JdbcTypeCode(SqlTypes.JSON)
    @Column(name = "document", nullable = false, columnDefinition = "jsonb")
    private JsonNode document;

    @Column(name = "published_at", nullable = false)
    private Instant publishedAt;

    @ColumnDefault("true")
    @Column(name = "home_new", nullable = false, insertable = false, updatable = false)
    private boolean homeNew;

    MentoringPlanVersion(MentoringPlan plan, int number, Instant now) {
        this.id = new Id(plan.getId(), number);
        this.workspaceId = plan.getWorkspaceId();
        this.document = plan.getDraft();
        this.publishedAt = now;
    }
}

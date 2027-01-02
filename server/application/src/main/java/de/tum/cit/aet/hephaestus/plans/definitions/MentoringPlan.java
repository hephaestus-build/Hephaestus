package de.tum.cit.aet.hephaestus.plans.definitions;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.Id;
import jakarta.persistence.Index;
import jakarta.persistence.Table;
import jakarta.persistence.UniqueConstraint;
import java.time.Instant;
import java.util.UUID;
import lombok.AccessLevel;
import lombok.Getter;
import lombok.NoArgsConstructor;
import lombok.Setter;
import org.hibernate.annotations.JdbcTypeCode;
import org.hibernate.type.SqlTypes;
import org.jspecify.annotations.Nullable;
import tools.jackson.databind.JsonNode;

/**
 * A Mentoring Plan of a workspace (ADR 0196): its draft and which version is published. It names no person. Its people
 * are rows of {@link MentoringPlanPerson}.
 */
@Entity
@Table(
        name = "mentoring_plan",
        uniqueConstraints =
                @UniqueConstraint(
                        name = "uk_mentoring_plan_workspace",
                        columnNames = {"id", "workspace_id"}),
        indexes = {
            @Index(name = "idx_mentoring_plan_workspace", columnList = "workspace_id"),
            @Index(name = "idx_mentoring_plan_published_version", columnList = "id, published_version")
        })
@Getter
@NoArgsConstructor(access = AccessLevel.PROTECTED)
public class MentoringPlan {
    @Id
    @Column(name = "id", nullable = false, columnDefinition = "UUID")
    private UUID id;

    @Column(name = "workspace_id", nullable = false)
    private long workspaceId;

    /** A {@link PlanDocument}, which can still have problems. */
    @Setter
    @JdbcTypeCode(SqlTypes.JSON)
    @Column(name = "draft", nullable = false, columnDefinition = "jsonb")
    private JsonNode draft;

    /** Counts each change of the draft, the audience, the contact and what is published. */
    @Column(name = "revision", nullable = false)
    private long revision;

    @Setter
    @Enumerated(EnumType.STRING)
    @Column(name = "audience", nullable = false, length = 16)
    private PlanAudience audience;

    /** The version that people see, or null while they see none. */
    @Setter
    @Column(name = "published_version")
    private @Nullable Integer publishedVersion;

    @Column(name = "created_at", nullable = false)
    private Instant createdAt;

    @Column(name = "updated_at", nullable = false)
    private Instant updatedAt;

    MentoringPlan(long workspaceId, JsonNode draft, Instant now) {
        this.id = UUID.randomUUID();
        this.workspaceId = workspaceId;
        this.draft = draft;
        this.revision = 1;
        this.audience = PlanAudience.WORKSPACE;
        this.createdAt = now;
        this.updatedAt = now;
    }

    /** Each change ends with this, so whoever read the plan before it gets a conflict. */
    public void changed(Instant now) {
        revision++;
        updatedAt = now;
    }
}

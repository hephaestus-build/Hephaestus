package de.tum.cit.aet.hephaestus.plans.programs;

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
 * A Program of a workspace (ADR 0196): its draft and which version is published. Its people are rows of {@link
 * ProgramPerson}.
 */
@Entity
@Table(
        name = "plan_program",
        uniqueConstraints =
                @UniqueConstraint(
                        name = "uk_plan_program_workspace",
                        columnNames = {"id", "workspace_id"}),
        indexes = {
            @Index(name = "idx_plan_program_workspace", columnList = "workspace_id"),
            @Index(name = "idx_plan_program_published_version", columnList = "id, published_version")
        })
@Getter
@NoArgsConstructor(access = AccessLevel.PROTECTED)
public class Program {
    @Id
    @Column(name = "id", nullable = false, columnDefinition = "UUID")
    private UUID id;

    @Column(name = "workspace_id", nullable = false)
    private long workspaceId;

    /** A {@link ProgramDocument}, which can still have problems. */
    @JdbcTypeCode(SqlTypes.JSON)
    @Column(name = "draft", nullable = false, columnDefinition = "jsonb")
    private JsonNode draft;

    /** The admin who saved the draft last. Null after that person is erased. */
    @Column(name = "author_id")
    private @Nullable Long authorId;

    /** Counts each change of the draft, the audience, the contact and what is published. */
    @Column(name = "revision", nullable = false)
    private long revision;

    @Setter
    @Enumerated(EnumType.STRING)
    @Column(name = "audience", nullable = false, length = 16)
    private ProgramAudience audience;

    /** The version that people see, or null while they see none. */
    @Setter
    @Column(name = "published_version")
    private @Nullable Integer publishedVersion;

    @Column(name = "created_at", nullable = false)
    private Instant createdAt;

    @Column(name = "updated_at", nullable = false)
    private Instant updatedAt;

    Program(long workspaceId, JsonNode draft, long author, Instant now) {
        this.id = UUID.randomUUID();
        this.workspaceId = workspaceId;
        this.draft = draft;
        this.authorId = author;
        this.revision = 1;
        this.audience = ProgramAudience.WORKSPACE;
        this.createdAt = now;
        this.updatedAt = now;
    }

    void write(JsonNode words, long author) {
        draft = words;
        authorId = author;
    }

    /** Takes words out of the draft. Who wrote the rest stays. */
    void erase(JsonNode rest) {
        draft = rest;
    }

    /** Each change ends with this, so whoever read the program before it gets a conflict. */
    public void changed(Instant now) {
        revision++;
        updatedAt = now;
    }
}

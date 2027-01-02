package de.tum.cit.aet.hephaestus.plans.programs;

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
import org.hibernate.annotations.Immutable;
import org.hibernate.annotations.JdbcTypeCode;
import org.hibernate.type.SqlTypes;
import org.jspecify.annotations.Nullable;
import tools.jackson.databind.JsonNode;

/** What an admin published. The database refuses each change of it, except an erasure of words or of its author. */
@Entity
@Immutable
@Table(
        name = "plan_program_version",
        indexes = @Index(name = "idx_plan_program_version_program", columnList = "program_id, workspace_id"))
@Getter
@NoArgsConstructor(access = AccessLevel.PROTECTED)
class ProgramVersion {
    /** @param number counts from 1 in each program */
    @Embeddable
    record Id(
            @Column(name = "program_id", nullable = false, columnDefinition = "UUID")
            UUID programId,

            @Column(name = "number", nullable = false) int number)
            implements Serializable {}

    @EmbeddedId
    private Id id;

    @Column(name = "workspace_id", nullable = false)
    private long workspaceId;

    /** A {@link ProgramDocument} without problems. */
    @JdbcTypeCode(SqlTypes.JSON)
    @Column(name = "document", nullable = false, columnDefinition = "jsonb")
    private JsonNode document;

    /** The admin who wrote it: who saved the draft last before it was published. Null after that person is erased. */
    @Column(name = "author_id")
    private @Nullable Long authorId;

    @Column(name = "published_at", nullable = false)
    private Instant publishedAt;

    ProgramVersion(Program program, int number, Instant now) {
        this.id = new Id(program.getId(), number);
        this.workspaceId = program.getWorkspaceId();
        this.document = program.getDraft();
        this.authorId = program.getAuthorId();
        this.publishedAt = now;
    }
}

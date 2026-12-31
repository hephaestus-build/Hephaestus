package de.tum.cit.aet.hephaestus.work.integrations.gitlab.project;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.IdClass;
import jakarta.persistence.Table;
import java.io.Serializable;
import lombok.Getter;
import lombok.NoArgsConstructor;
import org.hibernate.annotations.JdbcTypeCode;
import org.hibernate.type.SqlTypes;
import org.jspecify.annotations.Nullable;

/**
 * One person who can open a connected project, as the last complete list of its readers showed, and through what.
 * The database functions of the readers write the rows. Nothing writes them through this entity.
 */
@Entity
@Table(schema = "gitlab", name = "project_access")
@IdClass(ProjectAccess.Key.class)
@Getter
@NoArgsConstructor
public class ProjectAccess {

    @Id
    @Column(updatable = false)
    private long connectedProjectId;

    @Id
    @Column(updatable = false)
    private long readerNativeId;

    @Column(updatable = false)
    private long workspaceId;

    @Column(updatable = false)
    private long providerId;

    /** The names of {@code MemberOrigin} that give the access. Null: not known. */
    @JdbcTypeCode(SqlTypes.ARRAY)
    @Column(columnDefinition = "varchar(16)[]", updatable = false)
    private String @Nullable [] through;

    public record Key(long connectedProjectId, long readerNativeId) implements Serializable {}
}

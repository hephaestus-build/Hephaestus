package de.tum.cit.aet.hephaestus.work.integrations.gitlab.project;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.FetchType;
import jakarta.persistence.ForeignKey;
import jakarta.persistence.Id;
import jakarta.persistence.IdClass;
import jakarta.persistence.JoinColumn;
import jakarta.persistence.ManyToOne;
import jakarta.persistence.Table;
import java.io.Serializable;
import lombok.AccessLevel;
import lombok.Getter;
import lombok.NoArgsConstructor;
import org.hibernate.annotations.ColumnDefault;
import org.hibernate.annotations.OnDelete;
import org.hibernate.annotations.OnDeleteAction;

/**
 * One path at which a project of a group was seen, so that an address with an old path still finds it. The database
 * writes the rows. It keeps no path in a personal namespace, because that path begins with a login.
 */
@Entity
@Table(schema = "gitlab", name = "project_path")
@IdClass(ProjectPath.Key.class)
@Getter
@NoArgsConstructor(access = AccessLevel.PROTECTED)
public class ProjectPath {

    @Id
    private long projectId;

    @Id
    @Column(length = 512)
    private String path;

    /** Another project of the server was seen at this path too, so an address with it finds neither. */
    @Column(nullable = false)
    @ColumnDefault("false")
    private boolean ambiguous;

    @ManyToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(
            name = "project_id",
            nullable = false,
            insertable = false,
            updatable = false,
            foreignKey = @ForeignKey(name = "fk_project_path_project"))
    @OnDelete(action = OnDeleteAction.CASCADE)
    private Project project;

    public record Key(long projectId, String path) implements Serializable {}
}

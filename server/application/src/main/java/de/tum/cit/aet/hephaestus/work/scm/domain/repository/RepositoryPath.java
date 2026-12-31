package de.tum.cit.aet.hephaestus.work.scm.domain.repository;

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
 * One path at which a stored repository of an organization or a group was seen, so that an address with an old path
 * still finds it. The database writes the rows with each stored answer of the provider that names the owner. It keeps
 * no path of a personal repository, because that path begins with a login.
 */
@Entity
@Table(name = "repository_path")
@IdClass(RepositoryPath.Key.class)
@Getter
@NoArgsConstructor(access = AccessLevel.PROTECTED)
public class RepositoryPath {

    @Id
    @Column(name = "repository_id", nullable = false)
    private long repositoryId;

    @Id
    @Column(name = "path", nullable = false, length = 150)
    private String path;

    /** Another repository of the provider was seen at this path too, so an address with it finds neither. */
    @Column(name = "ambiguous", nullable = false)
    @ColumnDefault("false")
    private boolean ambiguous;

    @ManyToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(
            name = "repository_id",
            nullable = false,
            insertable = false,
            updatable = false,
            foreignKey = @ForeignKey(name = "fk_repository_path_repository"))
    @OnDelete(action = OnDeleteAction.CASCADE)
    private Repository repository;

    public record Key(long repositoryId, String path) implements Serializable {}
}

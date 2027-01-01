package de.tum.cit.aet.hephaestus.context.integrations.github.entities.items.repository.collaborator;

import de.tum.cit.aet.hephaestus.context.entities.items.scm.domain.user.ProviderUser;
import de.tum.cit.aet.hephaestus.context.integrations.github.entities.items.repository.Repository;
import jakarta.persistence.Column;
import jakarta.persistence.Embeddable;
import jakarta.persistence.EmbeddedId;
import jakarta.persistence.Entity;
import jakarta.persistence.FetchType;
import jakarta.persistence.ManyToOne;
import jakarta.persistence.MapsId;
import jakarta.persistence.Table;
import java.io.Serial;
import java.io.Serializable;
import lombok.AllArgsConstructor;
import lombok.EqualsAndHashCode;
import lombok.Getter;
import lombok.NoArgsConstructor;
import lombok.Setter;
import lombok.ToString;
import org.hibernate.annotations.SQLDelete;
import org.hibernate.jdbc.Expectation;

@Entity
@Table(name = "repository_collaborator", schema = "github")
// Two writers legitimately delete these rows: the sync's stale removal and the erasure sweep (#6185). An already
// deleted row is not an error. The entity has no version, so no optimistic lock check is skipped.
@SQLDelete(
        sql = "DELETE FROM github.repository_collaborator WHERE repository_id = ? AND user_id = ?",
        verify = Expectation.None.class)
@Getter
@Setter
@NoArgsConstructor
@EqualsAndHashCode(onlyExplicitlyIncluded = true)
@ToString
public class RepositoryCollaborator {

    @EmbeddedId
    @EqualsAndHashCode.Include
    private Id id = new Id();

    @ManyToOne(fetch = FetchType.LAZY)
    @MapsId("repositoryId")
    @ToString.Exclude
    private Repository repository;

    @ManyToOne(fetch = FetchType.LAZY)
    @MapsId("userId")
    @ToString.Exclude
    private ProviderUser user;

    @Column(name = "permission", columnDefinition = "text", nullable = false)
    private String permission;

    public RepositoryCollaborator(Repository repository, ProviderUser user, String permission) {
        this.repository = repository;
        this.user = user;
        this.permission = permission;
        this.id.setRepositoryId(repository.getId());
        this.id.setUserId(user.getId());
    }

    /** The provider's current role; an unknown one replaces a known one, which then proves nothing. */
    public void updatePermission(String permission) {
        this.permission = permission;
    }

    @Embeddable
    @Getter
    @Setter
    @NoArgsConstructor
    @AllArgsConstructor
    @EqualsAndHashCode
    public static class Id implements Serializable {

        @Serial
        private static final long serialVersionUID = 1L;

        @Column(name = "repository_id", nullable = false)
        private Long repositoryId;

        @Column(name = "user_id", nullable = false)
        private Long userId;
    }
}

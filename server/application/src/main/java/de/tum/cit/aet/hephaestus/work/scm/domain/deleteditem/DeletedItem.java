package de.tum.cit.aet.hephaestus.work.scm.domain.deleteditem;

import de.tum.cit.aet.hephaestus.work.scm.domain.repository.Repository;
import jakarta.persistence.Column;
import jakarta.persistence.Embeddable;
import jakarta.persistence.EmbeddedId;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.FetchType;
import jakarta.persistence.ForeignKey;
import jakarta.persistence.JoinColumn;
import jakarta.persistence.ManyToOne;
import jakarta.persistence.Table;
import java.io.Serial;
import java.io.Serializable;
import lombok.AccessLevel;
import lombok.EqualsAndHashCode;
import lombok.Getter;
import lombok.NoArgsConstructor;
import org.hibernate.annotations.OnDelete;
import org.hibernate.annotations.OnDeleteAction;

/**
 * The provider's ID of an issue, a merge request or a comment that the provider deleted, so no later delivery stores it
 * again. It holds no text and no author, and goes with its repository.
 */
@Entity
@Table(name = "deleted_item")
@Getter
@NoArgsConstructor(access = AccessLevel.PROTECTED)
public class DeletedItem {

    @EmbeddedId
    private Id id;

    @ManyToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(
            name = "repository_id",
            nullable = false,
            insertable = false,
            updatable = false,
            foreignKey = @ForeignKey(name = "fk_deleted_item_repository"))
    @OnDelete(action = OnDeleteAction.CASCADE)
    private Repository repository;

    @Embeddable
    @Getter
    @NoArgsConstructor(access = AccessLevel.PROTECTED)
    @EqualsAndHashCode
    public static class Id implements Serializable {

        @Serial
        private static final long serialVersionUID = 1L;

        @Column(name = "repository_id", nullable = false)
        private Long repositoryId;

        @Enumerated(EnumType.STRING)
        @Column(name = "kind", nullable = false, length = 16)
        private DeletedItemKind kind;

        @Column(name = "native_id", nullable = false)
        private Long nativeId;
    }
}

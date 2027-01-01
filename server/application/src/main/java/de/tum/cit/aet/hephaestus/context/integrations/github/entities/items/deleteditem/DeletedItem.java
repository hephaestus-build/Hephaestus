package de.tum.cit.aet.hephaestus.context.integrations.github.entities.items.deleteditem;

import de.tum.cit.aet.hephaestus.context.integrations.github.entities.items.repository.Repository;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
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
import org.hibernate.annotations.OnDelete;
import org.hibernate.annotations.OnDeleteAction;

/**
 * The provider's ID of an issue, a merge request or a comment that the provider deleted, so no later delivery stores it
 * again. It holds no text and no author, and goes with its repository.
 */
@Entity
@Table(name = "deleted_item", schema = "github")
@IdClass(DeletedItem.Key.class)
@Getter
@NoArgsConstructor(access = AccessLevel.PROTECTED)
public class DeletedItem {

    @Id
    @Column(name = "repository_id", nullable = false)
    private long repositoryId;

    @Id
    @Enumerated(EnumType.STRING)
    @Column(name = "kind", nullable = false, length = 16)
    private DeletedItemKind kind;

    @Id
    @Column(name = "native_id", nullable = false)
    private long nativeId;

    @ManyToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(
            name = "repository_id",
            nullable = false,
            insertable = false,
            updatable = false,
            foreignKey = @ForeignKey(name = "fk_deleted_item_repository"))
    @OnDelete(action = OnDeleteAction.CASCADE)
    private Repository repository;

    public record Key(long repositoryId, DeletedItemKind kind, long nativeId) implements Serializable {}
}

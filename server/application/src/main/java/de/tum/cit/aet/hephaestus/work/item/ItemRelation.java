package de.tum.cit.aet.hephaestus.work.item;

import jakarta.persistence.CheckConstraint;
import jakarta.persistence.Column;
import jakarta.persistence.Embeddable;
import jakarta.persistence.EmbeddedId;
import jakarta.persistence.Entity;
import jakarta.persistence.Index;
import jakarta.persistence.Table;
import lombok.Getter;
import org.jspecify.annotations.Nullable;

@Entity
@Table(
        check = @CheckConstraint(
                name = "ck_item_relation_endpoints",
                constraint = "from_item_id <> to_item_id"),
        name = "item_relation",
        indexes = @Index(
                name = "idx_item_relation_target",
                columnList = "workspace_id,connection_id,to_item_id,kind,from_item_id"))
public class ItemRelation {
    @Embeddable
    public record Key(
            @Column(name = "workspace_id") long workspaceId,
            @Column(name = "connection_id") long connectionId,
            @Column(name = "from_item_id") long fromItemId,
            @Column(length = 64) String kind,
            @Column(name = "to_item_id") long toItemId) {}

    @EmbeddedId
    @Getter
    private Key id;

    @Column(name = "occurrence_id", columnDefinition = "text")
    private @Nullable String occurrenceId;

    @Column(columnDefinition = "text")
    private String version;
}

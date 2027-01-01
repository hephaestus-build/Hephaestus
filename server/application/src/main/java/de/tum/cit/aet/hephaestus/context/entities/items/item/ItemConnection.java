package de.tum.cit.aet.hephaestus.context.entities.items.item;

import jakarta.persistence.CheckConstraint;
import jakarta.persistence.Column;
import jakarta.persistence.Embeddable;
import jakarta.persistence.EmbeddedId;
import jakarta.persistence.Entity;
import jakarta.persistence.Index;
import jakarta.persistence.Table;
import java.time.Instant;
import lombok.Getter;
import org.jspecify.annotations.Nullable;

@Entity
@Table(
        name = "item_connection",
        check =
                @CheckConstraint(
                        name = "ck_item_connection_parent",
                        constraint = "parent_item_id IS NULL OR parent_item_id <> item_id"),
        indexes = {
            @Index(name = "idx_item_connection_item", columnList = "workspace_id,item_id,connection_id"),
            @Index(name = "idx_item_connection_parent", columnList = "workspace_id,connection_id,parent_item_id")
        })
public class ItemConnection {
    @Embeddable
    public record Key(
            @Column(name = "workspace_id") long workspaceId,
            @Column(name = "connection_id") long connectionId,
            @Column(name = "item_id") long itemId) {}

    @EmbeddedId
    @Getter
    private Key id;

    @Column(name = "source_tool", nullable = false, length = 48, updatable = false)
    private String sourceTool;

    @Column(name = "server_id", nullable = false, updatable = false)
    private long serverId;

    @Column(name = "link_keys", columnDefinition = "text[]", updatable = false)
    private @Nullable String[] linkKeys;

    @Column(name = "parent_item_id", updatable = false)
    private @Nullable Long parentItemId;

    /** When this connection first supplied the item. Hephaestus knows no earlier act on it from its own events. */
    @Column(name = "followed_since", nullable = false, insertable = false, updatable = false)
    private Instant followedSince;
}

package de.tum.cit.aet.hephaestus.work.item;

import de.tum.cit.aet.hephaestus.work.itemevent.ItemKindConverter;
import de.tum.cit.aet.hephaestus.work.spi.ItemKind;
import jakarta.persistence.Column;
import jakarta.persistence.Convert;
import jakarta.persistence.Entity;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import jakarta.persistence.UniqueConstraint;
import java.time.Instant;
import lombok.EqualsAndHashCode;
import lombok.Getter;
import lombok.NoArgsConstructor;
import lombok.Setter;
import org.hibernate.annotations.ColumnDefault;
import org.hibernate.annotations.Formula;
import org.jspecify.annotations.Nullable;

@Entity
@Table(
        name = "item",
        uniqueConstraints = {
            @UniqueConstraint(
                    name = "uk_item_workspace",
                    columnNames = {"id", "workspace_id"}),
            // The target of the foreign keys that let only a listed item have people and listed work under it.
            @UniqueConstraint(
                    name = "uk_item_listed",
                    columnNames = {"id", "workspace_id", "listed"}),
            // The target of the foreign key that gives an item only connections of its own tool.
            @UniqueConstraint(
                    name = "uk_item_tool",
                    columnNames = {"id", "workspace_id", "source_tool"})
        })
@Getter
@Setter
@NoArgsConstructor
@EqualsAndHashCode(onlyExplicitlyIncluded = true)
public class Item {
    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    @EqualsAndHashCode.Include
    @Column(nullable = false, updatable = false)
    private Long id;

    @Column(name = "workspace_id", nullable = false)
    private long workspaceId;

    /**
     * The connection that Hephaestus reads and acts through, of all that read this work. An ended import names the one
     * that read it last. A submission has no connection.
     */
    @Formula("(SELECT own.connection_id FROM item_source own WHERE own.item_id=id)")
    private @Nullable Long connectionId;

    /** Whether that connection is active and reads repositories. */
    @Formula("EXISTS (SELECT 1 FROM item_source own JOIN workspace_source_provider active"
            + " ON active.connection_id=own.connection_id WHERE own.item_id=id)")
    private boolean connected;

    /** The original tool stays known even if the adapter leaves the installation. */
    @Column(length = 48, updatable = false)
    private @Nullable String sourceTool;

    @Convert(converter = ItemKindConverter.class)
    @Column(name = "kind", nullable = false, length = 64, updatable = false)
    private ItemKind kind;

    @Nullable
    @Column(name = "parent_id")
    private Long parentId;

    @Column(name = "source_id", nullable = false)
    private Long sourceId;

    /**
     * The provider of the source and its ID there. Written once, when the workspace stops using the source: the source
     * row can then go, and a later deletion in the tool names only this ID.
     */
    @Nullable
    @Column(name = "source_provider_id")
    private Long sourceProviderId;

    @Nullable
    @Column(name = "source_native_id")
    private Long sourceNativeId;

    @Column(name = "created_at", nullable = false)
    private Instant createdAt;

    /** Only the database functions item_end and item_restore write it. */
    @Nullable
    @Column(name = "removed_at", insertable = false, updatable = false)
    private Instant removedAt;

    /*
     * What a list shows and asks of an item, in the words of its tool. The tool's own tables hold the originals. Only
     * the database functions item_refresh, item_end and item_restore write these columns, so a saved entity never puts
     * back an older copy.
     */

    /**
     * Lists show the item. An item that is not listed has no words, no state, no dates and no people: its import ended,
     * or the source is deleted, confidential or erased, or the repository above it is not listed.
     */
    @ColumnDefault("false")
    @Column(name = "listed", nullable = false, insertable = false, updatable = false)
    private boolean listed;

    @Column(name = "title", columnDefinition = "TEXT", insertable = false, updatable = false)
    private @Nullable String title;

    @Column(name = "reference", insertable = false, updatable = false)
    private @Nullable String reference;

    @Column(name = "url", columnDefinition = "TEXT", insertable = false, updatable = false)
    private @Nullable String url;

    @Column(name = "status", length = 48, insertable = false, updatable = false)
    private @Nullable String status;

    @Column(name = "checks", length = 16, insertable = false, updatable = false)
    private @Nullable String checks;

    @Column(name = "opened_at", insertable = false, updatable = false)
    private @Nullable Instant openedAt;

    @Column(name = "ended_at", insertable = false, updatable = false)
    private @Nullable Instant endedAt;

    @Column(name = "last_event_at", insertable = false, updatable = false)
    private @Nullable Instant lastEventAt;

    /** The parent of a listed item. A foreign key asks that this parent is listed too. */
    @Column(name = "listed_parent_id", insertable = false, updatable = false)
    private @Nullable Long listedParentId;
}

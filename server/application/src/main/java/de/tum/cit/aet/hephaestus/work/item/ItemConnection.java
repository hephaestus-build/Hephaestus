package de.tum.cit.aet.hephaestus.work.item;

import jakarta.persistence.CheckConstraint;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.Index;
import jakarta.persistence.Table;
import jakarta.persistence.UniqueConstraint;
import java.time.Instant;
import org.jspecify.annotations.Nullable;

/** A later import on the same connection must never satisfy a pin to an earlier one. */
@Entity
@Table(
        check = @CheckConstraint(
                name = "ck_item_connection_parent",
                constraint = "parent_import_id IS NULL OR parent_import_id <> id"),
        name = "item_connection",
        uniqueConstraints = @UniqueConstraint(
                name = "uk_item_connection_scope",
                columnNames = {"workspace_id", "connection_id", "id"}),
        indexes = {
            @Index(name = "idx_item_connection_item", columnList = "workspace_id,item_id,connection_id"),
            @Index(name = "idx_item_connection_parent", columnList = "workspace_id,connection_id,parent_import_id")
        })
public class ItemConnection {
    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @Column(name = "workspace_id", updatable = false)
    private long workspaceId;

    @Column(name = "connection_id", updatable = false)
    private long connectionId;

    @Column(name = "item_id", updatable = false)
    private long itemId;

    @Column(name = "source_tool", length = 48, updatable = false)
    private String sourceTool;

    @Column(name = "server_id", updatable = false)
    private long serverId;

    @Column(name = "parent_import_id", updatable = false)
    private @Nullable Long parentImportId;

    @Column(name = "started_at", updatable = false)
    private Instant startedAt;

    @Column(name = "ended_at")
    private @Nullable Instant endedAt;
}

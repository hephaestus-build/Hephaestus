package de.tum.cit.aet.hephaestus.context.entities.items.item;

import de.tum.cit.aet.hephaestus.context.entities.events.ItemKindConverter;
import de.tum.cit.aet.hephaestus.context.entities.items.spi.ItemKind;
import jakarta.persistence.CheckConstraint;
import jakarta.persistence.Column;
import jakarta.persistence.Convert;
import jakarta.persistence.Entity;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import jakarta.persistence.UniqueConstraint;
import java.time.Instant;
import lombok.Getter;
import org.hibernate.annotations.Generated;
import org.hibernate.generator.EventType;
import org.jspecify.annotations.Nullable;

@Entity
@Table(
        check = @CheckConstraint(name = "ck_item_identity", constraint = """
                        (submission_id IS NOT NULL AND submission_id > 0 AND kind='design.board'
                            AND server_id IS NULL AND source_tool IS NULL AND native_id IS NULL
                            AND acting_connection_id IS NULL)
                        OR (submission_id IS NULL AND kind<>'design.board' AND server_id IS NOT NULL
                            AND source_tool IS NOT NULL AND native_id IS NOT NULL AND btrim(native_id)<>'')
                        """),
        name = "item",
        uniqueConstraints = {
            @UniqueConstraint(
                    name = "uk_item_workspace",
                    columnNames = {"id", "workspace_id"}),
            @UniqueConstraint(
                    name = "uk_item_server",
                    columnNames = {"workspace_id", "id", "source_tool", "server_id"}),
            @UniqueConstraint(
                    name = "uk_item_native",
                    columnNames = {"workspace_id", "server_id", "source_tool", "kind", "native_id"}),
            @UniqueConstraint(
                    name = "uk_item_submission",
                    columnNames = {"workspace_id", "kind", "submission_id"})
        })
@Getter
public class Item {
    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @Column(name = "workspace_id", nullable = false, updatable = false)
    private long workspaceId;

    @Column(name = "server_id", updatable = false)
    private @Nullable Long serverId;

    @Column(name = "source_tool", length = 48, updatable = false)
    private @Nullable String sourceTool;

    @Convert(converter = ItemKindConverter.class)
    @Column(nullable = false, length = ItemKind.MAX_LENGTH, updatable = false)
    private ItemKind kind;

    @Column(name = "native_id", columnDefinition = "text", updatable = false)
    private @Nullable String nativeId;

    /**
     * {@link #nativeId} as the number that GitHub and GitLab use. Row security keeps PostgreSQL from using an index for
     * a join on a cast, so a join with the rows of these tools names this column.
     */
    @Generated(event = EventType.INSERT)
    @Column(name = "native_number", insertable = false, updatable = false)
    private @Nullable Long nativeNumber;

    @Column(name = "submission_id", updatable = false)
    private @Nullable Long submissionId;

    @Column(name = "acting_connection_id")
    private @Nullable Long actingConnectionId;

    @Column(name = "created_at", nullable = false, updatable = false)
    private Instant createdAt;

    @Column(name = "removed_at")
    private @Nullable Instant removedAt;
}

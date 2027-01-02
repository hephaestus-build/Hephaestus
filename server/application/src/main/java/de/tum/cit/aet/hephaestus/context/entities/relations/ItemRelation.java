package de.tum.cit.aet.hephaestus.context.entities.relations;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.Index;
import jakarta.persistence.Table;
import java.time.Instant;
import org.jspecify.annotations.Nullable;

/**
 * A relation of one item or part to another. It belongs to the source copy, and a reader can reach the target through
 * a different connection. A part has a type and a key. Without them the relation is a fact of the item itself. The
 * database has the checks.
 */
@Entity
@Table(
        name = "item_relation",
        indexes = {
            @Index(name = "idx_item_relation_source", columnList = "workspace_id,connection_id,from_item_id,type"),
            @Index(name = "idx_item_relation_target", columnList = "workspace_id,to_item_id,type,from_item_id")
        })
public class ItemRelation {
    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @Column(name = "workspace_id", nullable = false)
    private long workspaceId;

    @Column(name = "connection_id", nullable = false)
    private long connectionId;

    @Column(name = "from_item_id", nullable = false)
    private long fromItemId;

    @Column(name = "from_part_type", length = 64)
    private @Nullable String fromPartType;

    @Column(name = "from_part_key", columnDefinition = "text")
    private @Nullable String fromPartKey;

    /** The version of the item or part that states the relation. */
    @Column(name = "from_version", nullable = false, columnDefinition = "text")
    private String fromVersion;

    @Column(nullable = false, length = 64)
    private String type;

    /** The word of the tool for a relation that it states, where it differs from the type. */
    @Column(name = "native_type", length = 64)
    private @Nullable String nativeType;

    @Column(name = "to_item_id")
    private @Nullable Long toItemId;

    /** The key of a link in a text whose item is not imported yet. */
    @Column(name = "to_link", length = 64)
    private @Nullable String toLink;

    @Column(name = "to_part_type", length = 64)
    private @Nullable String toPartType;

    @Column(name = "to_part_key", columnDefinition = "text")
    private @Nullable String toPartKey;

    @Column(name = "to_version", columnDefinition = "text")
    private @Nullable String toVersion;

    @Column(name = "since")
    private @Nullable Instant since;

    @Column(name = "until")
    private @Nullable Instant until;

    /** PROVIDER for a relation that the tool states, TEXT for a link in a text. */
    @Column(nullable = false, length = 8)
    private String origin;
}

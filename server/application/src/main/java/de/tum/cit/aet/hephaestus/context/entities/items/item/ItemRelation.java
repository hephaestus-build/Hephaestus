package de.tum.cit.aet.hephaestus.context.entities.items.item;

import jakarta.persistence.CheckConstraint;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.Index;
import jakarta.persistence.Table;
import org.jspecify.annotations.Nullable;

/** A link belongs to the source copy. A reader can reach the target through a different connection. */
@Entity
@Table(
        check =
                @CheckConstraint(
                        name = "ck_item_relation_endpoints",
                        constraint =
                                "(to_item_id IS NOT NULL AND from_item_id <> to_item_id AND to_link IS NULL) OR (to_item_id IS NULL AND kind = 'mentions' AND to_link IS NOT NULL AND length(to_link) = 64)"),
        name = "item_relation",
        indexes = {
            @Index(name = "idx_item_relation_source", columnList = "workspace_id,connection_id,from_item_id,kind"),
            @Index(name = "idx_item_relation_target", columnList = "workspace_id,to_item_id,kind,from_item_id")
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

    @Column(nullable = false, length = 64)
    private String kind;

    @Column(name = "to_item_id")
    private @Nullable Long toItemId;

    @Column(name = "to_link", length = 64)
    private @Nullable String toLink;

    @Column(name = "from_part", nullable = false, columnDefinition = "text")
    private String fromPart;

    @Column(name = "from_member", columnDefinition = "text")
    private @Nullable String fromMember;

    @Column(name = "from_place", nullable = false, columnDefinition = "text")
    private String fromPlace;

    @Column(nullable = false, columnDefinition = "text")
    private String version;

    @Column(name = "to_part", nullable = false, columnDefinition = "text")
    private String toPart;

    @Column(name = "to_member", columnDefinition = "text")
    private @Nullable String toMember;

    @Column(name = "to_place", columnDefinition = "text")
    private @Nullable String toPlace;

    @Column(name = "to_version", columnDefinition = "text")
    private @Nullable String toVersion;
}

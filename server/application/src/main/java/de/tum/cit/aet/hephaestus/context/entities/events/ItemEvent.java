package de.tum.cit.aet.hephaestus.context.entities.events;

import de.tum.cit.aet.hephaestus.context.entities.items.ItemEventView.Stop;
import de.tum.cit.aet.hephaestus.context.entities.items.spi.FoundBy;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import jakarta.persistence.UniqueConstraint;
import java.time.Instant;
import java.util.UUID;
import lombok.EqualsAndHashCode;
import lombok.Getter;
import lombok.NoArgsConstructor;
import lombok.Setter;
import org.hibernate.annotations.JdbcTypeCode;
import org.hibernate.type.SqlTypes;
import org.jspecify.annotations.Nullable;
import tools.jackson.databind.JsonNode;

// The changelog also holds two partial unique indexes, which JPA cannot express. uk_item_event_version: one event of a
// name per version and part, if the event is once_per_version. uk_item_event_source: one event of a name per source key
// and part. What an event changed is in item_event_change, which has no entity.
@Entity
@Table(
        name = "item_event",
        uniqueConstraints = {
            @UniqueConstraint(
                    name = "uk_item_event_workspace",
                    columnNames = {"id", "workspace_id"})
        })
@Getter
@Setter
@NoArgsConstructor
@EqualsAndHashCode(onlyExplicitlyIncluded = true)
public class ItemEvent {
    @Id
    @EqualsAndHashCode.Include
    @Column(nullable = false, updatable = false)
    private UUID id;

    @Column(name = "workspace_id", nullable = false)
    private long workspaceId;

    @Column(name = "item_id", nullable = false)
    private long itemId;

    @Column(name = "name", nullable = false, length = 128, updatable = false)
    private String name;

    /** The type of the part that the event is about. Null, with its key, for an event about the item as a whole. */
    @Nullable
    @Column(name = "part_type", length = 64, updatable = false)
    private String partType;

    /** The key of the part, which is unique for its type in the item. */
    @Nullable
    @Column(name = "part_key", columnDefinition = "text", updatable = false)
    private String partKey;

    /** The exact evidence version, or null when the source has never pinned one for this occasion. */
    @Nullable
    @Column(name = "item_version", columnDefinition = "text")
    private String itemVersion;

    /** The source's opaque fence for an occasion it could not pin; the version is pinned only while it holds. */
    @Nullable
    @Column(name = "pending_fence", length = 1024)
    private String pendingFence;

    /**
     * The provider event's own identity, so a redelivery of the same event records no second occasion, whatever the
     * item's version is by then. Null for an occasion whose source has no event identity.
     */
    @Nullable
    @Column(name = "source_key", length = 512)
    private String sourceKey;

    /** When Hephaestus stored the event. Retention, deadlines and the order of reviews count from it. */
    @Column(name = "recorded_at", nullable = false, insertable = false, updatable = false)
    private Instant recordedAt;

    /** When the act happened, as the provider dates exactly this act. Null if the provider gives no such time. */
    @Nullable
    @Column(name = "occurred_at", updatable = false)
    private Instant occurredAt;

    @Enumerated(EnumType.STRING)
    @Column(name = "found_by", nullable = false, length = 16)
    private FoundBy foundBy;

    @Nullable
    @Column(name = "actor_user_id")
    private Long actorUserId;

    /** The person for whom the actor acted. */
    @Nullable
    @Column(name = "on_behalf_of_user_id")
    private Long onBehalfOfUserId;

    /** Whether the kind declared at most one event of this name for each version, when the event was recorded. */
    @Column(name = "once_per_version", nullable = false, updatable = false)
    private boolean oncePerVersion;

    @Nullable
    @Column(name = "requested_by_id")
    private Long requestedById;

    @Nullable
    @Enumerated(EnumType.STRING)
    @Column(name = "stop_reason", length = 24)
    private Stop stopReason;

    @Nullable
    @Column(name = "pin_due_at")
    private Instant pinDueAt;

    /**
     * The source's own record of the occasion, retained with it before admission so a later change to the work cannot
     * replace it. Opaque to core apart from the {@code participants} it indexes for erasure. Null when the source
     * retains nothing; a statement of why it keeps no record when none could be kept, after the
     * item left the source, and once a copied person is erased.
     */
    @Nullable
    @JdbcTypeCode(SqlTypes.JSON)
    @Column(name = "evidence", columnDefinition = "jsonb")
    private JsonNode evidence;
}

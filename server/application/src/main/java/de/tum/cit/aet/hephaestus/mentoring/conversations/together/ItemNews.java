package de.tum.cit.aet.hephaestus.mentoring.conversations.together;

import jakarta.persistence.Column;
import jakarta.persistence.Embeddable;
import jakarta.persistence.EmbeddedId;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.Table;
import jakarta.persistence.UniqueConstraint;
import java.io.Serializable;
import java.time.Instant;
import java.util.List;
import java.util.UUID;
import lombok.AccessLevel;
import lombok.Getter;
import lombok.NoArgsConstructor;
import org.hibernate.annotations.Immutable;
import org.hibernate.annotations.JdbcTypeCode;
import org.hibernate.type.SqlTypes;
import org.jspecify.annotations.Nullable;

/** One piece of news of an item, with the number that it raised. It never changes. */
@Entity
@Immutable
@Table(
        name = "item_news",
        uniqueConstraints = {
            @UniqueConstraint(
                    name = "uk_item_news_delivery",
                    columnNames = {"workspace_id", "delivery_id"}),
            @UniqueConstraint(
                    name = "uk_item_news_id",
                    columnNames = {"item_id", "news_id"})
        })
@Getter
@NoArgsConstructor(access = AccessLevel.PROTECTED)
class ItemNews {
    @Embeddable
    record Id(
            @Column(name = "item_id", nullable = false) long itemId,
            @Column(name = "n", nullable = false) long n) implements Serializable {}

    @EmbeddedId
    private Id id;

    @Column(name = "workspace_id", nullable = false)
    private long workspaceId;

    /** The id of the cause. The same id a second time is the same news. */
    @Column(name = "news_id", nullable = false, columnDefinition = "TEXT")
    private String newsId;

    @Column(name = "what", nullable = false, columnDefinition = "TEXT")
    private String what;

    @JdbcTypeCode(SqlTypes.ARRAY)
    @Column(name = "touches", nullable = false, columnDefinition = "text[]")
    private String[] touches;

    @Enumerated(EnumType.STRING)
    @Column(name = "stops", nullable = false, length = 8)
    private Stops stops;

    /** The session that caused it. News never stops its own author. */
    @Column(name = "by_session", columnDefinition = "TEXT")
    private @Nullable String by;

    private @Nullable UUID deliveryId;

    @JdbcTypeCode(SqlTypes.JSON)
    @Column(columnDefinition = "jsonb")
    private SessionDeliveries.@Nullable Input delivery;

    private @Nullable Instant decidedAt;

    @Column(length = 64)
    private @Nullable String refusedReplyCall;

    void route(UUID deliveryId, SessionDeliveries.Input delivery) {
        this.deliveryId = deliveryId;
        this.delivery = delivery;
    }

    ItemNews(
            long workspaceId,
            long itemId,
            long n,
            String newsId,
            String what,
            List<String> touches,
            Stops stops,
            @Nullable String by) {
        this.id = new Id(itemId, n);
        this.workspaceId = workspaceId;
        this.newsId = newsId;
        this.what = what;
        this.touches = touches.toArray(String[]::new);
        this.stops = stops;
        this.by = by;
    }

    News news() {
        return new News(id.n(), newsId, what, List.of(touches), stops, by);
    }
}

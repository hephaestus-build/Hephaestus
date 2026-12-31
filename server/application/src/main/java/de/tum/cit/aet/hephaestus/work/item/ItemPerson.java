package de.tum.cit.aet.hephaestus.work.item;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import jakarta.persistence.UniqueConstraint;
import java.time.Instant;
import lombok.AccessLevel;
import lombok.EqualsAndHashCode;
import lombok.Getter;
import lombok.NoArgsConstructor;
import org.hibernate.annotations.ColumnDefault;
import org.hibernate.annotations.Immutable;
import org.jspecify.annotations.Nullable;

/**
 * A person of an item, for the lists that ask whose work it is. The rows are a copy of what the tool's own tables say.
 * The database refuses an erased person and removes the people of an item whose source is gone or became confidential.
 */
@Entity
@Immutable
@Table(
        name = "item_person",
        uniqueConstraints =
                @UniqueConstraint(
                        name = "uk_item_person",
                        columnNames = {"item_id", "role", "user_id", "since"}))
@Getter
@NoArgsConstructor(access = AccessLevel.PROTECTED)
@EqualsAndHashCode(onlyExplicitlyIncluded = true)
public class ItemPerson {
    /** What the person is to the item. A person can have several roles, and several reviews. */
    public enum Role {
        AUTHOR,
        ASSIGNEE,
        /** Asked for a review and has not answered. */
        REQUESTED,
        /** Has answered and is still listed as a reviewer. */
        REVIEWER,
        /** Submitted a review: one row for each of them. */
        REVIEWED
    }

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    @EqualsAndHashCode.Include
    @Column(nullable = false)
    private Long id;

    @Column(name = "item_id", nullable = false)
    private long itemId;

    @Column(name = "workspace_id", nullable = false)
    private long workspaceId;

    /** Always true: a foreign key asks that the item is listed as long as it names somebody. */
    @ColumnDefault("true")
    @Column(name = "listed", nullable = false)
    private boolean listed;

    @Column(name = "user_id", nullable = false)
    private long userId;

    @Enumerated(EnumType.STRING)
    @Column(name = "role", nullable = false, length = 16)
    private Role role;

    /** The time of the request or of the review. The other roles have none. */
    @Column(name = "since")
    private @Nullable Instant since;
}

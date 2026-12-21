package de.tum.cit.aet.hephaestus.mentor.runtime;

import de.tum.cit.aet.hephaestus.accounts.privacy.spi.PersonOwned;
import de.tum.cit.aet.hephaestus.mentor.spi.Producer;
import de.tum.cit.aet.hephaestus.platform.runtime.Lifecycle;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.Id;
import jakarta.persistence.Index;
import jakarta.persistence.Table;
import jakarta.persistence.UniqueConstraint;
import java.util.UUID;
import lombok.AccessLevel;
import lombok.Getter;
import lombok.NoArgsConstructor;
import org.hibernate.annotations.ColumnDefault;
import org.jspecify.annotations.Nullable;

/**
 * One canonical provider or app message, owned by the account of its verified author, or by a project team for a
 * member's question in the team's thread. Its producer is pinned at first insert, so edits and deletes follow
 * it across cutover and rollback. A delete leaves the row as a tombstone, so a create that arrives late opens nothing.
 * {@link MentorIntake} writes it.
 */
@Entity
@PersonOwned
@Table(
        name = "mentor_source",
        uniqueConstraints = {
            @UniqueConstraint(
                    name = "uk_mentor_source_message",
                    columnNames = {"binding_id", "container_id", "native_message_id"}),
            // A reference names its owner too: a foreign key ignores row-level security.
            @UniqueConstraint(
                    name = "uk_mentor_source_owner",
                    columnNames = {"account_id", "id"}),
            @UniqueConstraint(
                    name = "uk_mentor_source_owner_kind",
                    columnNames = {"account_id", "owner_kind", "id"}),
            @UniqueConstraint(
                    name = "uk_mentor_source_team",
                    columnNames = {"team_id", "workspace_id", "id"})
        },
        indexes = {
            @Index(name = "idx_mentor_source_workspace", columnList = "workspace_id"),
            @Index(name = "idx_mentor_source_review", columnList = "review_id, workspace_id")
        })
@Getter
@NoArgsConstructor(access = AccessLevel.PROTECTED)
public class MentorSource {
    @Id
    private UUID id;

    /** The asker, also for a team's question. */
    private long accountId;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false, length = 16)
    @ColumnDefault("'SLACK'")
    private Transport transport;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false, length = 16)
    @ColumnDefault("'PERSONAL'")
    private OwnerKind ownerKind;

    /** The owning team, set only for a {@link OwnerKind#TEAM} row. */
    private @Nullable UUID teamId;

    /** The review that a team's thread discusses, set only for a {@link OwnerKind#TEAM} row, which goes with it. */
    private @Nullable UUID reviewId;

    /** The Slack binding. An app question has none. */
    private @Nullable Long bindingId;

    /**
     * The binding's or the team's workspace: its purge and its Slack disconnect erase the source with its events and
     * request. Only a question that a person asks outside a workspace has none.
     */
    private @Nullable Long workspaceId;

    @Column(nullable = false)
    private String containerId;

    @Column(nullable = false)
    private String nativeMessageId;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false, length = 16)
    private Producer producer;

    /** The newest provider revision applied. */
    @Column(nullable = false, length = 64)
    private String revision;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false, length = 16)
    private State state;

    /**
     * Where the message was asked. An app question's container is its team thread and its native id its team message,
     * and its words stay in that message.
     */
    public enum Transport {
        SLACK,
        APP
    }

    public enum State implements Lifecycle<State> {
        LIVE,
        DELETED;

        @Override
        public boolean canTransitionTo(State next) {
            return this == LIVE && next == DELETED;
        }
    }
}

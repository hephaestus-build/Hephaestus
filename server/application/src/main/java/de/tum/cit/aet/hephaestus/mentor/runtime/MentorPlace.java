package de.tum.cit.aet.hephaestus.mentor.runtime;

import de.tum.cit.aet.hephaestus.core.privacy.spi.PersonOwned;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.Id;
import jakarta.persistence.Index;
import jakarta.persistence.Table;
import jakarta.persistence.UniqueConstraint;
import java.time.Instant;
import java.util.UUID;
import lombok.AccessLevel;
import lombok.Getter;
import lombok.NoArgsConstructor;
import org.hibernate.annotations.ColumnDefault;
import org.jspecify.annotations.Nullable;

/**
 * One history that one person reads (ADR 0159): their personal app conversation, their app conversation in a
 * workspace, a Slack DM or a Slack DM thread. Its coordinates never change. A workspace purge and a Slack disconnect
 * delete the workspace's Slack places, and each message goes with its place. An app place stays: the account owns it.
 */
@Entity
@PersonOwned
@Table(
        name = "mentor_place",
        uniqueConstraints = {
            @UniqueConstraint(
                    name = "uk_mentor_place_coordinates",
                    columnNames = {"account_id", "kind", "workspace_id", "binding_id", "container_id", "thread_root"}),
            // A reference names its owner too: a foreign key ignores row-level security.
            @UniqueConstraint(
                    name = "uk_mentor_place_owner",
                    columnNames = {"account_id", "id"})
        },
        indexes = @Index(name = "idx_mentor_place_workspace", columnList = "workspace_id"))
@Getter
@NoArgsConstructor(access = AccessLevel.PROTECTED)
public class MentorPlace {
    @Id
    private UUID id;

    private long accountId;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false, length = 16)
    private Kind kind;

    /** An app place's workspace mount, or none for the personal place. A Slack place names the binding's workspace. */
    private @Nullable Long workspaceId;

    /** The Slack binding. An app place has none. */
    private @Nullable Long bindingId;

    /** The Slack DM channel. An app place has none. */
    private @Nullable String containerId;

    /** The verified root ts of a Slack DM thread. */
    @Column(length = 64)
    private @Nullable String threadRoot;

    /** The place's last message number, 0 before its first; a writer raises it under the place's row lock. */
    @ColumnDefault("0")
    private long lastSeq;

    @Column(nullable = false)
    private Instant createdAt;

    public enum Kind {
        APP,
        SLACK_DM,
        SLACK_DM_THREAD
    }
}

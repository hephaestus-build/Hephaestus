package de.tum.cit.aet.hephaestus.mentor.runtime;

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
import org.jspecify.annotations.Nullable;

/** One admitted event per sealed board review. */
@Entity
@Table(
        name = "mentor_event",
        uniqueConstraints = {
            @UniqueConstraint(
                    name = "uk_mentor_event_review",
                    columnNames = {"review_id", "workspace_id"})
        },
        indexes = {
            @Index(name = "idx_mentor_event_board_request", columnList = "board_id, workspace_id, request_id")
        })
@Getter
@NoArgsConstructor(access = AccessLevel.PROTECTED)
public class MentorEvent {
    @Id
    private UUID id;

    @Column(nullable = false)
    private long boardId;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false, length = 32)
    private Kind kind;

    private @Nullable UUID requestId;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false, length = 16)
    private Disposition disposition;

    @Enumerated(EnumType.STRING)
    @Column(length = 32)
    private @Nullable Reason reason;

    @Column(nullable = false)
    private long workspaceId;

    private @Nullable UUID reviewId;

    private @Nullable UUID jobId;

    @Column(length = 64)
    private @Nullable String admissionDigest;

    @Column(nullable = false)
    private Instant occurredAt;

    @Column(nullable = false)
    private Instant receivedAt;

    enum Kind {
        REVIEW_SEALED
    }

    public enum Disposition {
        /** A sealed review waits for the mentor's review handler. */
        PENDING,
        /** The event opened its request at version 1. */
        OPENED,
        /** A newer revision raised the open request's version. */
        REVISED,
        /** A delete or a Stop fenced the request's delivery, and stopped the request if it was live. */
        FENCED,
        /** The event changed no request; the reason says why. */
        RECORDED
    }

    public enum Reason {
        UNAUTHORIZED,
        /** The actor's account is not the one that owns the message. */
        AUTHOR_MISMATCH,
        ALREADY_OPENED,
        NO_REQUEST,
        STALE_REVISION,
        SOURCE_DELETED,
        REQUEST_SETTLED,
        /** A Stop by a person who does not own the message. */
        NOT_OWNER,
        /** The transport's input guard kept the message's text from the mentor. */
        DIVERTED,
        EVENT_MISMATCH,
        AUTHOR_NOT_CONSENTING,
        AUTHOR_NOT_MEMBER,
        OWNER_REFUSED,
        MEMBER_UNAVAILABLE,
        BOARD_GONE,
        BOARD_REVIEWS_OFF,
        EXPIRED
    }
}

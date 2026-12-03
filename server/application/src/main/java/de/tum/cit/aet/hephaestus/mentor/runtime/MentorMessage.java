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
 * One message of a person's place, with the words that have no other home: a question that the person asked in the
 * app, or the mentor's answer to one of the person's requests. A Slack question keeps its words in the Slack store, and
 * a team question in the team's thread. A message is never edited: an edit of a settled request changes nothing, and
 * erasure deletes the row. A request has one question and at most one answer.
 */
@Entity
@PersonOwned
@Table(
        name = "mentor_message",
        uniqueConstraints = {
            @UniqueConstraint(
                    name = "uk_mentor_message_native",
                    columnNames = {"place_id", "native_id"}),
            @UniqueConstraint(
                    name = "uk_mentor_message_request",
                    columnNames = {"request_id", "kind"}),
            @UniqueConstraint(
                    name = "uk_mentor_message_seq",
                    columnNames = {"place_id", "seq"}),
            // A reference names its owner and place too: a foreign key ignores row-level security.
            @UniqueConstraint(
                    name = "uk_mentor_message_owner",
                    columnNames = {"account_id", "id"}),
            @UniqueConstraint(
                    name = "uk_mentor_message_place",
                    columnNames = {"account_id", "place_id", "id"})
        },
        indexes = {
            @Index(name = "idx_mentor_message_place", columnList = "account_id, place_id, created_at"),
            @Index(name = "idx_mentor_message_request", columnList = "account_id, owner_kind, request_id"),
            @Index(name = "idx_mentor_message_parent", columnList = "account_id, place_id, parent_message_id")
        })
@Getter
@NoArgsConstructor(access = AccessLevel.PROTECTED)
public class MentorMessage {
    @Id
    private UUID id;

    /** The place's owner. */
    private long accountId;

    @Column(nullable = false)
    private UUID placeId;

    /** Always {@code PERSONAL}: the request key names it, so a message never rests on a team's request. */
    @Column(nullable = false, length = 16, insertable = false, updatable = false)
    @ColumnDefault("'PERSONAL'")
    private String ownerKind;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false, length = 16)
    private Kind kind;

    /** A question's client event id, or an answer's own id: a retried ask finds the first message. */
    @Column(nullable = false, length = 64)
    private String nativeId;

    /** The request that the question opened, or that the answer answers. */
    @Column(nullable = false)
    private UUID requestId;

    /** The top-level question whose thread this question is in. */
    private @Nullable UUID parentMessageId;

    /** The message's number in its place, from 1, in the order the place received them. */
    @ColumnDefault("0")
    private long seq;

    @Column(nullable = false, columnDefinition = "TEXT")
    private String text;

    /** A question's page, as the label the person asked from. It grants no access. */
    @Column(length = 500)
    private @Nullable String pageContext;

    @Column(nullable = false)
    private Instant createdAt;

    public enum Kind {
        QUESTION,
        ANSWER
    }
}

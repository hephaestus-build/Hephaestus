package de.tum.cit.aet.hephaestus.mentoring.conversations.together;

import de.tum.cit.aet.hephaestus.context.evidence.EvidenceWriters.Writers;
import de.tum.cit.aet.hephaestus.context.evidence.Looked;
import jakarta.persistence.Column;
import jakarta.persistence.Embeddable;
import jakarta.persistence.EmbeddedId;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.Index;
import jakarta.persistence.Table;
import jakarta.persistence.UniqueConstraint;
import java.io.Serializable;
import java.time.Instant;
import java.util.List;
import java.util.Set;
import java.util.stream.Stream;
import lombok.AccessLevel;
import lombok.Getter;
import lombok.NoArgsConstructor;
import org.hibernate.annotations.ColumnDefault;
import org.hibernate.annotations.JdbcTypeCode;
import org.hibernate.type.SqlTypes;
import org.jspecify.annotations.Nullable;

/** A send that passed the check, with the state it was decided on. It is saved before the tool is reached. */
@Entity
@Table(
        name = "send_intent",
        indexes = @Index(name = "idx_send_intent_settled_by", columnList = "settled_by"),
        uniqueConstraints =
                @UniqueConstraint(
                        name = "uk_send_intent_key",
                        columnNames = {"workspace_id", "intent_key"}))
@Getter
@NoArgsConstructor(access = AccessLevel.PROTECTED)
class SendIntent {
    @Embeddable
    record Id(
            @Column(name = "item_id", nullable = false) long itemId,

            @Column(name = "intent_key", nullable = false, columnDefinition = "TEXT")
            String key)
            implements Serializable {}

    @EmbeddedId
    private Id id;

    @Column(name = "workspace_id", nullable = false)
    private long workspaceId;

    @Column(name = "by_session", nullable = false, columnDefinition = "TEXT")
    private String by;

    @Enumerated(EnumType.STRING)
    @Column(name = "kind", nullable = false, length = 16)
    private Intent.Kind kind;

    @JdbcTypeCode(SqlTypes.ARRAY)
    @Column(name = "covers", nullable = false, columnDefinition = "text[]")
    private String[] covers;

    /** For each covered entry, in the same order, the parts of the text that tell it, separated by a comma. */
    @JdbcTypeCode(SqlTypes.ARRAY)
    @Column(name = "parts", nullable = false, columnDefinition = "text[]")
    private String[] parts;

    @JdbcTypeCode(SqlTypes.ARRAY)
    @Column(name = "depends_on", nullable = false, columnDefinition = "text[]")
    private String[] dependsOn;

    /** The item's number on which the sender decided. */
    @Column(name = "seen", nullable = false)
    private long seen;

    @Enumerated(EnumType.STRING)
    @Column(name = "state", nullable = false, length = 16)
    private Intent.State state;

    /** Why the tool refused it, or why it was not sent. */
    @Column(name = "reason", columnDefinition = "TEXT")
    private @Nullable String reason;

    @Column(name = "receipt", columnDefinition = "TEXT")
    private @Nullable String receipt;

    /** The person who looked at the work when nobody could prove what a write did. */
    @Column(name = "settled_by")
    private @Nullable Long settledBy;

    @Column(name = "settled_at")
    private @Nullable Instant settledAt;

    /** Whose words the text rests on, by their key. It names people whom the text does not tell. */
    @JdbcTypeCode(SqlTypes.ARRAY)
    @Column(name = "writer_keys", nullable = false, columnDefinition = "text[]")
    private String[] writerKeys;

    /** Those of them who had an account. */
    @JdbcTypeCode(SqlTypes.ARRAY)
    @Column(name = "writer_account_ids", nullable = false, columnDefinition = "bigint[]")
    private Long[] writerAccountIds;

    /** What the sender had looked at before it wrote the text, by the {@link Looked names} of a look. */
    @JdbcTypeCode(SqlTypes.ARRAY)
    @Column(name = "looked", nullable = false, columnDefinition = "text[]")
    private String[] looked;

    /** No text rests on something that came later. The database sets it. */
    @ColumnDefault("now()")
    @Column(name = "saved_at", nullable = false, insertable = false, updatable = false)
    private @Nullable Instant savedAt;

    SendIntent(
            long workspaceId,
            long itemId,
            String key,
            String by,
            Intent.Kind kind,
            List<EntryKey> covers,
            List<List<String>> parts,
            List<String> dependsOn,
            long seen,
            Writers writers,
            Set<String> looked) {
        this.id = new Id(itemId, key);
        this.workspaceId = workspaceId;
        this.by = by;
        this.kind = kind;
        this.covers = covers.stream().map(EntryKey::text).toArray(String[]::new);
        this.parts = parts.stream().map(some -> String.join(",", some)).toArray(String[]::new);
        this.dependsOn = dependsOn.toArray(String[]::new);
        this.seen = seen;
        this.writerKeys = writers.keys().toArray(String[]::new);
        this.writerAccountIds = writers.accounts().toArray(Long[]::new);
        this.looked = looked.stream().sorted().toArray(String[]::new);
        this.state = Intent.State.SAVED;
    }

    String key() {
        return id.key();
    }

    List<EntryKey> covered() {
        return List.of(covers).stream().map(EntryKey::parse).toList();
    }

    List<List<String>> told() {
        return Stream.of(parts)
                .map(some -> some.isEmpty() ? List.<String>of() : List.of(some.split(",")))
                .toList();
    }

    List<String> grounds() {
        return List.of(dependsOn);
    }

    void state(Intent.State next) {
        state = next;
    }

    void because(@Nullable String why) {
        reason = why;
    }

    void failed(String why) {
        state = Intent.State.FAILED;
        reason = why;
    }

    void settled(long person, Instant at) {
        settledBy = person;
        settledAt = at;
    }

    /** Whether a comment must go, because its author wants it or because of an erasure. No news and no session stops that. */
    boolean wish() {
        return by.equals(Sessions.AUTHOR) || by.equals(Sessions.ERASURE);
    }

    /** The comment of a {@link #wish}, for the news of the item. It does not say that somebody is erased. */
    String unwanted() {
        return by.equals(Sessions.AUTHOR) ? "the comment that the author wants removed" : "the comment that must go";
    }

    boolean open() {
        return state == Intent.State.SAVED || state == Intent.State.ATTEMPTING;
    }

    void confirmed(String nativeId) {
        state = Intent.State.CONFIRMED;
        reason = null;
        receipt = nativeId;
    }

    Intent intent() {
        return new Intent(id.key(), by, kind, covered(), told(), grounds(), seen, state, reason, receipt);
    }
}

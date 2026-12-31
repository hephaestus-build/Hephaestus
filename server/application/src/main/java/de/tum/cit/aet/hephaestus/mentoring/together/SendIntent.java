package de.tum.cit.aet.hephaestus.mentoring.together;

import jakarta.persistence.Column;
import jakarta.persistence.Embeddable;
import jakarta.persistence.EmbeddedId;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.Table;
import jakarta.persistence.UniqueConstraint;
import java.io.Serializable;
import java.util.List;
import lombok.AccessLevel;
import lombok.Getter;
import lombok.NoArgsConstructor;
import org.hibernate.annotations.JdbcTypeCode;
import org.hibernate.type.SqlTypes;
import org.jspecify.annotations.Nullable;

/** A send that passed the check, with the state it was decided on. It is saved before the tool is reached. */
@Entity
@Table(
        name = "send_intent",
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

    @JdbcTypeCode(SqlTypes.ARRAY)
    @Column(name = "depends_on", nullable = false, columnDefinition = "text[]")
    private String[] dependsOn;

    /** The item's number on which the sender decided. */
    @Column(name = "seen", nullable = false)
    private long seen;

    @Enumerated(EnumType.STRING)
    @Column(name = "state", nullable = false, length = 16)
    private Intent.State state;

    /** Why the tool refused it. */
    @Column(name = "reason", columnDefinition = "TEXT")
    private @Nullable String reason;

    @Column(name = "receipt", columnDefinition = "TEXT")
    private @Nullable String receipt;

    SendIntent(
            long workspaceId,
            long itemId,
            String key,
            String by,
            Intent.Kind kind,
            List<EntryKey> covers,
            List<String> dependsOn,
            long seen) {
        this.id = new Id(itemId, key);
        this.workspaceId = workspaceId;
        this.by = by;
        this.kind = kind;
        this.covers = covers.stream().map(EntryKey::text).toArray(String[]::new);
        this.dependsOn = dependsOn.toArray(String[]::new);
        this.seen = seen;
        this.state = Intent.State.SAVED;
    }

    String key() {
        return id.key();
    }

    List<EntryKey> covered() {
        return List.of(covers).stream().map(EntryKey::parse).toList();
    }

    List<String> grounds() {
        return List.of(dependsOn);
    }

    void state(Intent.State next) {
        state = next;
    }

    void failed(String why) {
        state = Intent.State.FAILED;
        reason = why;
    }

    boolean open() {
        return state == Intent.State.SAVED || state == Intent.State.ATTEMPTING;
    }

    void confirmed(String nativeId) {
        state = Intent.State.CONFIRMED;
        receipt = nativeId;
    }

    Intent intent() {
        return new Intent(id.key(), by, kind, covered(), grounds(), seen, state, reason, receipt);
    }
}

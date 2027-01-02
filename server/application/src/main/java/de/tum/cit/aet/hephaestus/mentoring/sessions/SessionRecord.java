package de.tum.cit.aet.hephaestus.mentoring.sessions;

import de.tum.cit.aet.hephaestus.context.evidence.Looked;
import de.tum.cit.aet.hephaestus.platform.runtime.Lifecycle;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.Id;
import jakarta.persistence.Index;
import jakarta.persistence.Table;
import java.time.Instant;
import java.util.UUID;
import lombok.AccessLevel;
import lombok.Getter;
import lombok.NoArgsConstructor;
import org.hibernate.annotations.ColumnDefault;
import org.hibernate.annotations.JdbcTypeCode;
import org.hibernate.type.SqlTypes;
import org.jspecify.annotations.Nullable;

/**
 * A durable session that has a store in the runtime. The store holds its words and its pending inputs.
 *
 * <p>An erasure, a purge, a move of accounts or a change to the model wait invalidates the version that
 * {@link OpenQuestions} checked before it asked the runtime.
 */
@Entity
@Table(
        name = "session",
        indexes = {
            @Index(name = "ix_session_workspace", columnList = "workspace_id"),
            @Index(name = "ix_session_account", columnList = "account_id")
        })
@Getter
@NoArgsConstructor(access = AccessLevel.PROTECTED)
public class SessionRecord {
    public enum State implements Lifecycle<State> {
        OPEN,
        CLOSED;

        @Override
        public boolean canTransitionTo(State next) {
            return this == OPEN && next == CLOSED;
        }
    }

    /** {@code personal:<workspace>/<account>}, {@code shared:<item>} or {@code shared:<workspace>/<place>}. */
    @Id
    @Column(columnDefinition = "text")
    private String address;

    private long workspaceId;

    /** The person of a personal session. A shared session has none. */
    private @Nullable Long accountId;

    @Enumerated(EnumType.STRING)
    @ColumnDefault("'OPEN'")
    @Column(nullable = false, columnDefinition = "text")
    private State state;

    @Column(nullable = false)
    private Instant createdAt;

    private @Nullable UUID modelWait;

    /** The session goes on by itself then, without a word to the server. Null means that it waits for a change. */
    private @Nullable Instant modelWaitUntil;

    /** What the session wrote after a look in this time must end. Null means that nothing waits. */
    private @Nullable Instant copiesGoneFrom;

    private @Nullable Instant copiesGoneTo;

    /** The {@link Looked names} of what such a look showed. Null means every look in this time. */
    @JdbcTypeCode(SqlTypes.ARRAY)
    @Column(name = "copies_gone_items", columnDefinition = "text[]")
    private String @Nullable [] copiesGoneItems;
}

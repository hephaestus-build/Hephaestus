package de.tum.cit.aet.hephaestus.mentoring.runtime;

import de.tum.cit.aet.hephaestus.platform.runtime.Lifecycle;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.Id;
import jakarta.persistence.Index;
import jakarta.persistence.Table;
import java.time.Instant;
import lombok.AccessLevel;
import lombok.Getter;
import lombok.NoArgsConstructor;
import org.hibernate.annotations.ColumnDefault;
import org.hibernate.annotations.JdbcTypeCode;
import org.hibernate.type.SqlTypes;
import org.jspecify.annotations.Nullable;

/**
 * A durable session that has a store in the runtime. The store holds its words. This row only says that the store
 * exists, so that a purge, an erasure and a backup reach it.
 *
 * <p>Only an erasure, a purge and a move of accounts change a stored row. {@link OpenQuestions} relies on that: each
 * change of the row ends the questions of the session that are on their way.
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

    /** {@code personal:<workspace>/<account>} or {@code shared:<item>}. */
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

    /** What the session wrote after a look in this time must end. Null means that nothing waits. */
    private @Nullable Instant copiesGoneFrom;

    private @Nullable Instant copiesGoneTo;

    /** The items that such a look showed. Null means every look in this time. */
    @JdbcTypeCode(SqlTypes.ARRAY)
    private long @Nullable [] copiesGoneItems;
}

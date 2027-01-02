package de.tum.cit.aet.hephaestus.mentoring.conversations.together;

import jakarta.persistence.Column;
import jakarta.persistence.Embeddable;
import jakarta.persistence.EmbeddedId;
import jakarta.persistence.Entity;
import jakarta.persistence.Table;
import java.io.Serializable;
import lombok.AccessLevel;
import lombok.Getter;
import lombok.NoArgsConstructor;

/** A session that ended or failed for good on this item. A later problem gets no private entry for it. */
@Entity
@Table(name = "feedback_delivery_ended_session")
@Getter
@NoArgsConstructor(access = AccessLevel.PROTECTED)
class EndedSession {
    @Embeddable
    record Id(
            @Column(name = "item_id", nullable = false) long itemId,

            @Column(name = "session", nullable = false, columnDefinition = "TEXT")
            String session)
            implements Serializable {}

    @EmbeddedId
    private Id id;

    @Column(name = "workspace_id", nullable = false)
    private long workspaceId;

    EndedSession(long workspaceId, long itemId, String session) {
        this.id = new Id(itemId, session);
        this.workspaceId = workspaceId;
    }
}

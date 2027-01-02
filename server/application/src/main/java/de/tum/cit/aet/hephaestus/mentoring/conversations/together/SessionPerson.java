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

/**
 * A session holds a note or a message about a person or a tool account. An erasure of that subject goes to
 * each session that has a row here. The subject is the account id of a person, or {@code tool:<id>} ({@link People}).
 */
@Entity
@Table(name = "session_person")
@Getter
@NoArgsConstructor(access = AccessLevel.PROTECTED)
class SessionPerson {
    @Embeddable
    record Id(
            @Column(name = "workspace_id", nullable = false) long workspaceId,

            @Column(name = "session", nullable = false, columnDefinition = "TEXT")
            String session,

            @Column(name = "subject", nullable = false, columnDefinition = "TEXT")
            String subject)
            implements Serializable {}

    @EmbeddedId
    private Id id;
}

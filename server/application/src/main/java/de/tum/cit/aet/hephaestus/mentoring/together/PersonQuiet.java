package de.tum.cit.aet.hephaestus.mentoring.together;

import jakarta.persistence.Column;
import jakarta.persistence.Embeddable;
import jakarta.persistence.EmbeddedId;
import jakarta.persistence.Entity;
import jakarta.persistence.Table;
import java.io.Serializable;
import java.time.Instant;
import lombok.AccessLevel;
import lombok.Getter;
import lombok.NoArgsConstructor;

/**
 * A person said "not now" to their Mentor. It holds for every item of the workspace until the time. The reason is
 * never stored.
 */
@Entity
@Table(name = "person_quiet")
@Getter
@NoArgsConstructor(access = AccessLevel.PROTECTED)
class PersonQuiet {
    @Embeddable
    record Id(
            @Column(name = "workspace_id", nullable = false) long workspaceId,
            @Column(name = "account_id", nullable = false) long accountId)
            implements Serializable {}

    @EmbeddedId
    private Id id;

    @Column(name = "quiet_until", nullable = false)
    private Instant until;

    PersonQuiet(long workspaceId, long accountId, Instant until) {
        this.id = new Id(workspaceId, accountId);
        this.until = until;
    }

    long workspaceId() {
        return id.workspaceId();
    }

    long person() {
        return id.accountId();
    }

    void until(Instant next) {
        until = next;
    }
}

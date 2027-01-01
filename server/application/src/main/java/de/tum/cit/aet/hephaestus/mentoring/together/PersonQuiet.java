package de.tum.cit.aet.hephaestus.mentoring.together;

import de.tum.cit.aet.hephaestus.reviews.review.AgreedMoment;
import jakarta.persistence.CascadeType;
import jakarta.persistence.Column;
import jakarta.persistence.Embeddable;
import jakarta.persistence.EmbeddedId;
import jakarta.persistence.Entity;
import jakarta.persistence.FetchType;
import jakarta.persistence.JoinColumn;
import jakarta.persistence.OneToOne;
import jakarta.persistence.Table;
import java.io.Serializable;
import java.time.Instant;
import lombok.AccessLevel;
import lombok.Getter;
import lombok.NoArgsConstructor;

/**
 * A person said "not now" to Hephaestus. It holds for every item of the workspace until the time. The reason is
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

    @OneToOne(fetch = FetchType.LAZY, cascade = CascadeType.ALL, optional = false, orphanRemoval = true)
    @JoinColumn(name = "moment_id", nullable = false)
    private AgreedMoment moment;

    Instant getUntil() {
        return moment.getDueAt();
    }

    PersonQuiet(long workspaceId, long accountId, String cause, Instant until) {
        this.id = new Id(workspaceId, accountId);
        this.moment = new AgreedMoment(workspaceId, null, "session", cause, until);
    }

    long workspaceId() {
        return id.workspaceId();
    }

    long person() {
        return id.accountId();
    }

    void until(String cause, Instant next) {
        moment.move(cause, next);
    }
}

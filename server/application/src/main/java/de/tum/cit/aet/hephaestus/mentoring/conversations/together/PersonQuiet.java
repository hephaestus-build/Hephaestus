package de.tum.cit.aet.hephaestus.mentoring.conversations.together;

import jakarta.persistence.Column;
import jakarta.persistence.Embeddable;
import jakarta.persistence.EmbeddedId;
import jakarta.persistence.Entity;
import jakarta.persistence.Table;
import java.io.Serializable;
import java.util.UUID;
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
public class PersonQuiet {
    @Embeddable
    record Id(
            @Column(name = "workspace_id", nullable = false) long workspaceId,
            @Column(name = "account_id", nullable = false) long accountId)
            implements Serializable {}

    @EmbeddedId
    private Id id;

    @Column(name = "moment_id", nullable = false, unique = true)
    private UUID momentId;

    PersonQuiet(long workspaceId, long accountId, UUID momentId) {
        this.id = new Id(workspaceId, accountId);
        this.momentId = momentId;
    }
}

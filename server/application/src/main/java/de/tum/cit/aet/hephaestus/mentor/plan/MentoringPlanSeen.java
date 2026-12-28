package de.tum.cit.aet.hephaestus.mentor.plan;

import de.tum.cit.aet.hephaestus.accounts.privacy.spi.PersonOwned;
import jakarta.persistence.Column;
import jakarta.persistence.Embeddable;
import jakarta.persistence.EmbeddedId;
import jakarta.persistence.Entity;
import jakarta.persistence.Index;
import jakarta.persistence.Table;
import java.io.Serializable;
import java.util.UUID;
import org.hibernate.annotations.Immutable;

@Entity
@PersonOwned
@Immutable
@Table(
        name = "mentoring_plan_seen",
        indexes = @Index(name = "idx_mentoring_plan_seen_plan", columnList = "plan_id, workspace_id"))
class MentoringPlanSeen {
    @Embeddable
    record Id(
            @Column(name = "account_id", nullable = false) long accountId,

            @Column(name = "plan_id", nullable = false, columnDefinition = "UUID")
            UUID planId)
            implements Serializable {}

    @EmbeddedId
    @SuppressWarnings("UnusedVariable") // Hibernate reads the key. Receipt writes use a SQL upsert.
    private Id id;

    @Column(name = "version", nullable = false)
    private int version;

    @Column(name = "workspace_id", nullable = false)
    private long workspaceId;
}

package de.tum.cit.aet.hephaestus.plans.participants;

import de.tum.cit.aet.hephaestus.platform.privacy.spi.PersonOwned;
import jakarta.persistence.Column;
import jakarta.persistence.Embeddable;
import jakarta.persistence.EmbeddedId;
import jakarta.persistence.Entity;
import jakarta.persistence.Index;
import jakarta.persistence.Table;
import java.io.Serializable;
import java.time.Instant;
import java.util.UUID;
import lombok.AccessLevel;
import lombok.Getter;
import lombok.NoArgsConstructor;
import org.jspecify.annotations.Nullable;

/**
 * What one person changed about one milestone of a plan, for themself. Only this person reads it. A milestone that the
 * person did not change has no row.
 *
 * <p>The row names the key of the milestone. It stays when a version leaves the milestone out, or when the person leaves
 * the workspace. It has no effect then, and it counts again when the person sees the milestone in a published plan again.
 * After leaving, a plan for named people needs an admin who names the person again.
 */
@Entity
@PersonOwned
@Table(
        name = "mentoring_plan_person_milestone",
        indexes = @Index(name = "idx_mentoring_plan_person_milestone_plan", columnList = "plan_id, workspace_id"))
@Getter
@NoArgsConstructor(access = AccessLevel.PROTECTED)
class MentoringPlanPersonMilestone {
    @Embeddable
    record Id(
            @Column(name = "account_id", nullable = false) long accountId,

            @Column(name = "plan_id", nullable = false, columnDefinition = "UUID")
            UUID planId,

            @Column(name = "milestone", nullable = false, length = 64)
            String milestone)
            implements Serializable {}

    @EmbeddedId
    private Id id;

    @Column(name = "workspace_id", nullable = false)
    private long workspaceId;

    /** Kept as a difference, not as a date. Thus, it moves along when the milestone of the plan moves. */
    @Column(name = "days_later", nullable = false)
    private int daysLater;

    @Column(name = "left_out", nullable = false)
    private boolean leftOut;

    @Nullable
    @Column(name = "done_at")
    private Instant doneAt;
}

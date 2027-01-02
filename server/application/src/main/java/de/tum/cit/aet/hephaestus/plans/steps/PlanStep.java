package de.tum.cit.aet.hephaestus.plans.steps;

import de.tum.cit.aet.hephaestus.platform.privacy.spi.PersonOwned;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Index;
import jakarta.persistence.Table;
import jakarta.persistence.UniqueConstraint;
import java.time.Instant;
import java.util.UUID;
import lombok.AccessLevel;
import lombok.Getter;
import lombok.NoArgsConstructor;
import org.jspecify.annotations.Nullable;

/**
 * What one person changed about one step of a program, for themself. Only this person reads it. A step that the person
 * did not change has no row.
 *
 * <p>The row names the key of the step. It stays when a version leaves the step out, or when the person leaves the
 * workspace. It has no effect then, and it counts again when the person sees the step in a published program again.
 * After leaving, a program for named people needs an admin who names the person again.
 */
@Entity
@PersonOwned
@Table(
        name = "plan_step",
        uniqueConstraints =
                @UniqueConstraint(
                        name = "uk_plan_step_program",
                        columnNames = {"account_id", "program_id", "step_key"}),
        indexes = @Index(name = "idx_plan_step_program", columnList = "program_id, workspace_id"))
@Getter
@NoArgsConstructor(access = AccessLevel.PROTECTED)
class PlanStep {
    @Id
    @Column(name = "id", nullable = false, columnDefinition = "UUID")
    private UUID id;

    @Column(name = "account_id", nullable = false)
    private long accountId;

    @Column(name = "workspace_id", nullable = false)
    private long workspaceId;

    @Column(name = "program_id", nullable = false, columnDefinition = "UUID")
    private UUID programId;

    @Column(name = "step_key", nullable = false, length = 64)
    private String stepKey;

    /** Kept as a difference, not as a date. Thus, it moves along when the step of the program moves. */
    @Column(name = "days_later", nullable = false)
    private int daysLater;

    /** Beside {@link #doneAt}, not instead of it: a step that the person brings back is as done as it was before. */
    @Column(name = "left_out", nullable = false)
    private boolean leftOut;

    @Nullable
    @Column(name = "done_at")
    private Instant doneAt;
}

package de.tum.cit.aet.hephaestus.plans.goals;

import de.tum.cit.aet.hephaestus.platform.privacy.spi.PersonOwned;
import de.tum.cit.aet.hephaestus.platform.runtime.ContinuingLifecycle;
import de.tum.cit.aet.hephaestus.platform.runtime.Lifecycle;
import io.swagger.v3.oas.annotations.media.Schema;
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
import org.jspecify.annotations.Nullable;
import org.springframework.modulith.NamedInterface;

/**
 * What a person wants to reach: a goal in their own words, an outcome of one workspace, or both. It belongs to the
 * account. Hephaestus uses it only in the workspace where it was written, until the person says that it counts
 * everywhere.
 */
@Entity
@PersonOwned
@Table(
        name = "plan_goal",
        indexes = {
            @Index(name = "ix_plan_goal_account", columnList = "account_id"),
            @Index(name = "ix_plan_goal_outcome", columnList = "outcome_id, outcome_kind, workspace_id")
        })
@Getter
@NoArgsConstructor(access = AccessLevel.PROTECTED)
public class Goal {
    @NamedInterface(name = "goals", propagate = false)
    @Schema(name = "GoalStartedBy")
    public enum StartedBy {
        PERSON,
        HEPHAESTUS
    }

    @NamedInterface(name = "goals", propagate = false)
    @Schema(name = "GoalState")
    @ContinuingLifecycle("The person can take up each goal again")
    public enum State implements Lifecycle<State> {
        ACTIVE,
        REACHED,
        ENDED;

        @Override
        public boolean canTransitionTo(State next) {
            return next != this;
        }
    }

    /** A competency or a learning outcome with the name that it had when the person chose it. */
    public record Chosen(long workspaceId, long outcomeId, String name) {}

    @Id
    private UUID id;

    private long accountId;

    @Column(columnDefinition = "text")
    private @Nullable String words;

    /**
     * Where the goal was written, or null on the page of the account. It stays when the workspace is deleted, so the
     * goal does not appear in another one.
     */
    private @Nullable Long workspaceId;

    /** Beside the workspace, not instead of it, so the person can also take it back. */
    @ColumnDefault("false")
    private boolean everywhere;

    private @Nullable Long outcomeId;

    /** If the workspace is deleted, the database makes this name the words of a goal without words. */
    @Column(columnDefinition = "text")
    private @Nullable String outcomeChosenAs;

    /** A part of the key to the outcome, so that no goal can name an activity or a resource. */
    @Column(nullable = false, length = 32)
    @ColumnDefault("'OUTCOME'")
    private String outcomeKind = "OUTCOME";

    @Enumerated(EnumType.STRING)
    @Column(nullable = false, columnDefinition = "text")
    private StartedBy startedBy;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false, columnDefinition = "text")
    private State state;

    @ColumnDefault("1")
    private long revision;

    @Column(nullable = false)
    private Instant createdAt;

    public Goal(
            UUID id,
            long accountId,
            StartedBy startedBy,
            @Nullable Long workspaceId,
            Content content,
            State state,
            Instant createdAt) {
        this.id = id;
        this.accountId = accountId;
        this.startedBy = startedBy;
        this.workspaceId = workspaceId;
        put(content);
        this.state = state;
        this.createdAt = createdAt;
        revision = 1;
    }

    /**
     * What a goal says and where it counts.
     *
     * @param everywhere whether every workspace uses it. A goal that names an outcome stays in the workspace of it
     */
    public record Content(@Nullable String words, @Nullable Chosen outcome, boolean everywhere) {
        public Content {
            if (words == null && outcome == null)
                throw new IllegalArgumentException("A goal needs words or an outcome");
            if (everywhere && outcome != null)
                throw new IllegalArgumentException("A goal that names an outcome stays in its workspace");
        }
    }

    public Content getContent() {
        return new Content(words, getOutcome(), everywhere);
    }

    /** The same values change nothing, so a repeated request keeps the revision. */
    public void change(Content content, State newState) {
        if (content.equals(getContent()) && state == newState) return;
        put(content);
        state = newState;
        revision++;
    }

    /** Whether the page and the Mentor of this workspace use the goal. */
    public boolean countsIn(long workspace) {
        return everywhere || (workspaceId != null && workspaceId == workspace);
    }

    public @Nullable Chosen getOutcome() {
        return workspaceId == null || outcomeId == null || outcomeChosenAs == null
                ? null
                : new Chosen(workspaceId, outcomeId, outcomeChosenAs);
    }

    private void put(Content content) {
        words = content.words();
        everywhere = content.everywhere();
        var outcome = content.outcome();
        if (outcome != null) workspaceId = outcome.workspaceId();
        outcomeId = outcome == null ? null : outcome.outcomeId();
        outcomeChosenAs = outcome == null ? null : outcome.name();
    }
}

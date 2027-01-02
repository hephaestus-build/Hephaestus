package de.tum.cit.aet.hephaestus.profile.goals;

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
import java.util.Objects;
import java.util.UUID;
import lombok.AccessLevel;
import lombok.Getter;
import lombok.NoArgsConstructor;
import org.hibernate.annotations.ColumnDefault;
import org.jspecify.annotations.Nullable;

/**
 * What a person works on: a goal in their own words, an outcome of one workspace, or both. It belongs to the account.
 * Without a workspace it goes with the person to every workspace.
 */
@Entity
@PersonOwned
@Table(
        name = "learning_goal",
        indexes = {
            @Index(name = "ix_learning_goal_account", columnList = "account_id"),
            @Index(name = "ix_learning_goal_outcome", columnList = "outcome_id, outcome_kind, workspace_id")
        })
@Getter
@NoArgsConstructor(access = AccessLevel.PROTECTED)
public class LearningGoal {
    @Schema(name = "LearningGoalStartedBy")
    public enum StartedBy {
        PERSON,
        HEPHAESTUS
    }

    @Schema(name = "LearningGoalState")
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
     * The only workspace that shows the goal. It stays without the outcome, also after the workspace is deleted, until
     * the person keeps the goal as their own.
     */
    private @Nullable Long workspaceId;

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

    public LearningGoal(
            UUID id,
            long accountId,
            StartedBy startedBy,
            @Nullable String words,
            @Nullable Chosen outcome,
            State state,
            Instant createdAt) {
        this.id = id;
        this.accountId = accountId;
        this.startedBy = startedBy;
        this.words = words;
        choose(outcome);
        this.state = state;
        this.createdAt = createdAt;
        revision = 1;
    }

    /** The same values change nothing, so a repeated request keeps the revision. */
    public void change(@Nullable String newWords, @Nullable Chosen newOutcome, State newState) {
        if (Objects.equals(words, newWords) && Objects.equals(getOutcome(), newOutcome) && state == newState) return;
        words = newWords;
        choose(newOutcome);
        state = newState;
        revision++;
    }

    /** Ends the tie to the workspace of a goal that names no outcome. */
    public void keepAsOwn() {
        if (outcomeId != null) throw new IllegalStateException("The goal names an outcome of its workspace");
        workspaceId = null;
        revision++;
    }

    public @Nullable Chosen getOutcome() {
        return workspaceId == null || outcomeId == null || outcomeChosenAs == null
                ? null
                : new Chosen(workspaceId, outcomeId, outcomeChosenAs);
    }

    private void choose(@Nullable Chosen outcome) {
        if (outcome != null) workspaceId = outcome.workspaceId();
        outcomeId = outcome == null ? null : outcome.outcomeId();
        outcomeChosenAs = outcome == null ? null : outcome.name();
    }
}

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
 * What a person works on: a goal in their own words, a competency of one workspace, or both. It belongs to the account.
 * Without a workspace it goes with the person to every workspace.
 */
@Entity
@PersonOwned
@Table(
        name = "learning_goal",
        indexes = {
            @Index(name = "ix_learning_goal_account", columnList = "account_id"),
            @Index(name = "ix_learning_goal_competency", columnList = "competency_id, competency_kind, workspace_id")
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

    /** A competency with the name that it had when the person chose it. */
    public record Chosen(long workspaceId, long competencyId, String name) {}

    @Id
    private UUID id;

    private long accountId;

    @Column(columnDefinition = "text")
    private @Nullable String words;

    /** Stays when the goal loses its competency, so that no other workspace gets the goal. */
    private @Nullable Long workspaceId;

    private @Nullable Long competencyId;

    /** If the competency is deleted, the database makes this name the words of a goal without words. */
    @Column(columnDefinition = "text")
    private @Nullable String competencyChosenAs;

    /** A part of the key to the competency, so that no goal can name a practice. */
    @Column(nullable = false, length = 16)
    @ColumnDefault("'COMPETENCY'")
    private String competencyKind = "COMPETENCY";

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
            @Nullable Chosen competency,
            State state,
            Instant createdAt) {
        this.id = id;
        this.accountId = accountId;
        this.startedBy = startedBy;
        this.words = words;
        choose(competency);
        this.state = state;
        this.createdAt = createdAt;
        revision = 1;
    }

    /** The same values change nothing, so a repeated request keeps the revision. */
    public void change(@Nullable String newWords, @Nullable Chosen newCompetency, State newState) {
        if (Objects.equals(words, newWords) && Objects.equals(getCompetency(), newCompetency) && state == newState)
            return;
        words = newWords;
        choose(newCompetency);
        state = newState;
        revision++;
    }

    public @Nullable Chosen getCompetency() {
        return workspaceId == null || competencyId == null || competencyChosenAs == null
                ? null
                : new Chosen(workspaceId, competencyId, competencyChosenAs);
    }

    private void choose(@Nullable Chosen competency) {
        if (competency != null) workspaceId = competency.workspaceId();
        competencyId = competency == null ? null : competency.competencyId();
        competencyChosenAs = competency == null ? null : competency.name();
    }
}

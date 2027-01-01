package de.tum.cit.aet.hephaestus.mentoring.memory;

import de.tum.cit.aet.hephaestus.accounts.privacy.spi.PersonOwned;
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

/** A learning goal of a person, in words. It goes with the person to every workspace. */
@Entity
@PersonOwned
@Table(name = "learning_goal", indexes = @Index(name = "ix_learning_goal_account", columnList = "account_id"))
@Getter(AccessLevel.PACKAGE)
@NoArgsConstructor(access = AccessLevel.PROTECTED)
public class LearningGoal {
    @Schema(name = "LearningGoalStartedBy")
    enum StartedBy {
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

    @Id
    private UUID id;

    private long accountId;

    @Column(nullable = false, columnDefinition = "text")
    private String words;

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

    LearningGoal(UUID id, long accountId, StartedBy startedBy, String words, State state, Instant createdAt) {
        this.id = id;
        this.accountId = accountId;
        this.startedBy = startedBy;
        this.words = words;
        this.state = state;
        this.createdAt = createdAt;
        revision = 1;
    }

    /** The same words and state change nothing, so a repeated request keeps the revision. */
    void change(String newWords, State newState) {
        if (words.equals(newWords) && state == newState) return;
        words = newWords;
        state = newState;
        revision++;
    }
}

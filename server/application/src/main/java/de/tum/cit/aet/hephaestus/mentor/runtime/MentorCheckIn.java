package de.tum.cit.aet.hephaestus.mentor.runtime;

import de.tum.cit.aet.hephaestus.core.Lifecycle;
import de.tum.cit.aet.hephaestus.core.privacy.spi.PersonOwned;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.Id;
import jakarta.persistence.Index;
import jakarta.persistence.Table;
import jakarta.persistence.UniqueConstraint;
import java.time.DayOfWeek;
import java.time.Instant;
import java.time.LocalTime;
import java.util.UUID;
import lombok.AccessLevel;
import lombok.Getter;
import lombok.NoArgsConstructor;
import org.jspecify.annotations.Nullable;

/**
 * A weekly check-in that a person agreed with the mentor. It belongs to the account and has no workspace. A goal
 * Forget deletes the check-ins about the goal, and a check-in's delete takes its occurrences with it.
 */
@Entity
@PersonOwned
@Table(
        name = "mentor_check_in",
        uniqueConstraints = {
            @UniqueConstraint(
                    name = "uk_mentor_check_in_request",
                    columnNames = {"account_id", "request_id"}),
            // A reference names its owner too: a foreign key ignores row-level security.
            @UniqueConstraint(
                    name = "uk_mentor_check_in_account",
                    columnNames = {"account_id", "id"})
        },
        indexes = @Index(name = "idx_mentor_check_in_goal", columnList = "account_id, goal_id"))
@Getter
@NoArgsConstructor(access = AccessLevel.PROTECTED)
public class MentorCheckIn {
    @Id
    private UUID id;

    private long accountId;

    /** The create request's id: a repeated create returns the first check-in. */
    @Column(nullable = false)
    private UUID requestId;

    /** The personal goal that the check-in follows up, or none. */
    private @Nullable UUID goalId;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false, length = 9)
    private DayOfWeek weekday;

    /** When it is due on {@link #weekday}, in {@link #timeZone}. */
    @Column(nullable = false)
    private LocalTime localTime;

    /** An IANA zone id. */
    @Column(nullable = false, length = 64)
    private String timeZone;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false, length = 16)
    private State state;

    private long revision;

    @Column(nullable = false)
    private Instant createdAt;

    @Column(nullable = false)
    private Instant updatedAt;

    /** Pause and Resume reverse each other. Stop is final: its reverse is a new check-in. */
    public enum State implements Lifecycle<State> {
        ACTIVE,
        PAUSED,
        STOPPED;

        @Override
        public boolean canTransitionTo(State next) {
            return switch (this) {
                case ACTIVE -> next == PAUSED || next == STOPPED;
                case PAUSED -> next == ACTIVE || next == STOPPED;
                case STOPPED -> false;
            };
        }
    }
}

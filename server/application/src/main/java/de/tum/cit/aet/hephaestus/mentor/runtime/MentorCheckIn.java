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
import java.time.ZoneId;
import java.util.Objects;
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

    /** A new active check-in at revision 1. */
    public MentorCheckIn(
            long accountId,
            UUID requestId,
            @Nullable UUID goalId,
            DayOfWeek weekday,
            LocalTime localTime,
            ZoneId timeZone,
            Instant now) {
        this.id = UUID.randomUUID();
        this.accountId = accountId;
        this.requestId = requestId;
        this.goalId = goalId;
        this.weekday = weekday;
        this.localTime = localTime;
        this.timeZone = timeZone.getId();
        this.state = State.ACTIVE;
        this.revision = 1;
        this.createdAt = now;
        this.updatedAt = now;
    }

    public CheckInSchedule schedule() {
        return new CheckInSchedule(weekday, localTime, ZoneId.of(timeZone));
    }

    /**
     * Moves the check-in to {@code target} with the given schedule. A field that is left out keeps its value. Returns
     * whether anything changed: only a change raises the revision. A change of state must be one that {@link State}
     * allows, so nothing leaves a stopped check-in.
     */
    public boolean change(
            State target,
            @Nullable DayOfWeek weekday,
            @Nullable LocalTime localTime,
            @Nullable ZoneId timeZone,
            Instant now) {
        if (target != state && !state.canTransitionTo(target)) {
            throw new IllegalStateException("A check-in cannot move from " + state + " to " + target + ".");
        }
        if (state == State.STOPPED) throw new IllegalStateException("A stopped check-in is final.");
        var nextWeekday = Objects.requireNonNullElse(weekday, this.weekday);
        var nextTime = Objects.requireNonNullElse(localTime, this.localTime);
        var nextZone = timeZone == null ? this.timeZone : timeZone.getId();
        boolean changed = target != state
                || nextWeekday != this.weekday
                || !nextTime.equals(this.localTime)
                || !nextZone.equals(this.timeZone);
        if (!changed) return false;
        this.state = target;
        this.weekday = nextWeekday;
        this.localTime = nextTime;
        this.timeZone = nextZone;
        this.revision++;
        this.updatedAt = now;
        return true;
    }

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

package de.tum.cit.aet.hephaestus.mentor.runtime;

import de.tum.cit.aet.hephaestus.core.privacy.spi.PersonOwned;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import jakarta.persistence.UniqueConstraint;
import java.time.Instant;
import java.util.UUID;
import lombok.AccessLevel;
import lombok.Getter;
import lombok.NoArgsConstructor;
import org.jspecify.annotations.Nullable;

/**
 * One due date of a {@link MentorCheckIn} and what the mentor did with it: a notice, or a silence with its reason.
 * There is one occurrence per check-in and due key, so a restart or a second replica never adds a second one.
 */
@Entity
@PersonOwned
@Table(
        name = "mentor_check_in_occurrence",
        uniqueConstraints =
                @UniqueConstraint(
                        name = "uk_mentor_check_in_occurrence_due",
                        columnNames = {"account_id", "check_in_id", "due_key"}))
@Getter
@NoArgsConstructor(access = AccessLevel.PROTECTED)
public class MentorCheckInOccurrence {
    @Id
    private UUID id;

    private long accountId;

    @Column(nullable = false)
    private UUID checkInId;

    /** The due date that the occurrence stands for. */
    @Column(nullable = false, length = 64)
    private String dueKey;

    @Column(nullable = false)
    private Instant dueAt;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false, length = 16)
    private Outcome outcome;

    /** Why the occurrence stayed silent; set exactly for {@link Outcome#SILENCE}. */
    @Column(length = 64)
    private @Nullable String reason;

    @Column(nullable = false)
    private Instant createdAt;

    public enum Outcome {
        NOTICE,
        SILENCE
    }
}

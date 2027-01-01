package de.tum.cit.aet.hephaestus.context.commands.emergencystop;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import java.time.Instant;
import java.util.UUID;
import lombok.Getter;
import lombok.NoArgsConstructor;
import org.hibernate.annotations.ColumnDefault;
import org.hibernate.annotations.Immutable;
import org.jspecify.annotations.Nullable;

/**
 * The one row of the emergency stop. While it is missing, the stop is off. The audit trail names who changed it.
 * {@link EmergencyStopRepository} writes it in SQL.
 */
@Entity
@Immutable
@Table(name = "emergency_stop")
@Getter
@NoArgsConstructor
class EmergencyStopRow {
    @Id
    private Long id;

    @Column(name = "engaged", nullable = false)
    @ColumnDefault("false")
    private boolean engaged;

    /** When an admin turned the stop on last. A release keeps it. */
    @Column(name = "stopped_at")
    private @Nullable Instant stoppedAt;

    /** A new random value at each change. A request to release the stop names it. */
    @Column(name = "revision", nullable = false)
    @ColumnDefault("gen_random_uuid()")
    private UUID revision;
}

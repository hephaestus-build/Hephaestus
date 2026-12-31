package de.tum.cit.aet.hephaestus.actions.silentmode;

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

/** The one row of silent mode. While it is missing, silent mode is on. {@link SilentModeRepository} writes it in SQL. */
@Entity
@Immutable
@Table(name = "silent_mode")
@Getter
@NoArgsConstructor
class SilentMode {
    @Id
    private Long id;

    @Column(name = "engaged", nullable = false)
    @ColumnDefault("true")
    private boolean engaged;

    /** Why an admin turned silent mode on; cleared when it is turned off. */
    @Column(name = "reason", length = 500)
    private @Nullable String reason;

    @Column(name = "changed_at")
    private @Nullable Instant changedAt;

    /** The admin of the last change. Null after a restore and after the erasure of the admin. */
    @Column(name = "changed_by_account_id")
    private @Nullable Long changedByAccountId;

    /** When an admin stopped the instance last. The emergency stop has its own state here: it never changes silent mode. */
    @Column(name = "stopped_at")
    private @Nullable Instant stoppedAt;

    /** When an admin ended that stop; null while it is on. */
    @Column(name = "released_at")
    private @Nullable Instant releasedAt;

    /** A new random value at each change, so each change gives a new tag. */
    @Column(name = "revision", nullable = false)
    @ColumnDefault("gen_random_uuid()")
    private UUID revision;
}

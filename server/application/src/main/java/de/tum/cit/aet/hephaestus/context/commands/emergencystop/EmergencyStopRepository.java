package de.tum.cit.aet.hephaestus.context.commands.emergencystop;

import de.tum.cit.aet.hephaestus.platform.tenancy.WorkspaceAgnostic;
import java.time.Instant;
import java.util.Optional;
import java.util.UUID;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.Repository;
import org.springframework.data.repository.query.Param;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

@WorkspaceAgnostic("One row for the whole instance: a CHECK allows only id = 1, and the row names no workspace")
@Transactional(readOnly = true)
interface EmergencyStopRepository extends Repository<EmergencyStopRow, Long> {
    @Query(value = "SELECT COALESCE((SELECT engaged FROM emergency_stop WHERE id = 1), FALSE)", nativeQuery = true)
    boolean readEngaged();

    @Query(value = "SELECT engaged FROM emergency_stop WHERE id = 1 FOR SHARE", nativeQuery = true)
    Optional<Boolean> shareEngaged();

    @Query(value = "SELECT engaged FROM emergency_stop WHERE id = 1 FOR UPDATE", nativeQuery = true)
    Optional<Boolean> lock();

    @Query("SELECT s FROM EmergencyStopRow s WHERE s.id = 1")
    Optional<EmergencyStopRow> find();

    @Transactional(propagation = Propagation.MANDATORY)
    @Modifying(clearAutomatically = true)
    @Query(value = """
            INSERT INTO emergency_stop (id, engaged, stopped_at) VALUES (1, TRUE, clock_timestamp())
            ON CONFLICT (id) DO UPDATE SET engaged = TRUE, stopped_at = clock_timestamp(),
                revision = gen_random_uuid()
            """, nativeQuery = true)
    void turnOn();

    /** Writes the audit event of a stop that no organization made. The database refuses it without a restore hold. */
    @Transactional(propagation = Propagation.MANDATORY)
    @Query(value = "SELECT public.record_stop_after_restore()", nativeQuery = true)
    long recordStopAfterRestore();

    @Query(value = "SELECT clock_timestamp()", nativeQuery = true)
    Instant now();

    /** Returns 0 when another change came first, or when the stop is off. */
    @Transactional(propagation = Propagation.MANDATORY)
    @Modifying(clearAutomatically = true)
    @Query(value = """
            UPDATE emergency_stop SET engaged = FALSE, revision = gen_random_uuid()
            WHERE id = 1 AND engaged AND revision = :expected
            """, nativeQuery = true)
    int turnOff(@Param("expected") UUID expected);
}

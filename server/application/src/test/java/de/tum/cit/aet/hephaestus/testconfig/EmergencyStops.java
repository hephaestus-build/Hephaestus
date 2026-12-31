package de.tum.cit.aet.hephaestus.testconfig;

import de.tum.cit.aet.hephaestus.platform.egress.EmergencyStopQuery;
import java.time.Instant;
import java.util.Optional;
import org.jspecify.annotations.Nullable;
import org.springframework.jdbc.core.JdbcTemplate;

/** The emergency stop of a test: an answer that the test controls, or the stored state in the row of silent mode. */
public final class EmergencyStops implements EmergencyStopQuery {
    /** No admin ever stopped the instance. */
    public static final EmergencyStopQuery NEVER = new EmergencyStops();

    private boolean stopped;
    private @Nullable Instant endedUntil;

    public void stop() {
        stopped = true;
        endedUntil = Instant.now();
    }

    public void release() {
        stopped = false;
        endedUntil = Instant.now();
    }

    @Override
    public Optional<Instant> endedUntil() {
        return Optional.ofNullable(endedUntil);
    }

    @Override
    public boolean isStopped() {
        return stopped;
    }

    /** Leaves silent mode as it is. A missing row reads as on, and it is stored so. */
    public static void stop(JdbcTemplate jdbc) {
        jdbc.update("""
                INSERT INTO silent_mode (id, stopped_at) VALUES (1, now())
                ON CONFLICT (id) DO UPDATE SET stopped_at = now(), released_at = NULL
                """);
    }

    public static void release(JdbcTemplate jdbc) {
        jdbc.update("UPDATE silent_mode SET released_at = now() WHERE id = 1");
    }

    public static void forget(JdbcTemplate jdbc) {
        jdbc.update("UPDATE silent_mode SET stopped_at = NULL, released_at = NULL WHERE id = 1");
    }
}

package de.tum.cit.aet.hephaestus.core.database;

import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

/** The statement behind the team redaction lock ({@code core.redaction.TeamRedactionLock}). */
@Component
@RequiredArgsConstructor
public class TeamRedactionLockStatement {
    private final JdbcTemplate jdbc;

    /**
     * Takes {@code lock_team_redaction()} however long its holder runs, as a copy and an erasure wait for each other: a
     * workspace purge can hold it for longer than the pool's lock bound. Only this wait: {@code DEFAULT} is the
     * session's value, so the rest of the transaction keeps the bound.
     */
    @Transactional(propagation = Propagation.MANDATORY)
    public void takeUnbounded() {
        jdbc.execute("SET LOCAL lock_timeout = 0");
        jdbc.query("SELECT public.lock_team_redaction()", rs -> {});
        jdbc.execute("SET LOCAL lock_timeout TO DEFAULT");
    }
}

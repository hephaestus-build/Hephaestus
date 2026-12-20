package de.tum.cit.aet.hephaestus.workspaces.redaction;

import java.sql.SQLException;
import lombok.RequiredArgsConstructor;
import org.springframework.dao.CannotAcquireLockException;
import org.springframework.jdbc.UncategorizedSQLException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

/** The statements behind the team redaction lock ({@code workspaces.redaction.TeamRedactionLock}). */
@Component
@RequiredArgsConstructor
public class TeamRedactionLockStatement {
    private static final String TAKE = "SELECT public.lock_team_redaction()";
    private static final String TAKE_SHARED = "SELECT public.lock_team_redaction_shared()";

    private final JdbcTemplate jdbc;

    /**
     * Takes {@code lock_team_redaction()} within the pool's lock bound. Past it the caller gets a retryable
     * {@code CannotAcquireLockException}, and its transaction applies nothing.
     */
    @Transactional(propagation = Propagation.MANDATORY)
    public void takeWithinTheBound() {
        withinTheBound(TAKE);
    }

    /** Takes {@code lock_team_redaction_shared()} within the pool's lock bound, as {@link #takeWithinTheBound} does. */
    @Transactional(propagation = Propagation.MANDATORY)
    public void takeSharedWithinTheBound() {
        withinTheBound(TAKE_SHARED);
    }

    private void withinTheBound(String take) {
        try {
            jdbc.query(take, rs -> {});
        } catch (UncategorizedSQLException failure) {
            // PostgreSQL reports lock_timeout as lock_not_available. Spring's default translator may leave it raw.
            if (failure.getCause() instanceof SQLException cause && "55P03".equals(cause.getSQLState()))
                throw new CannotAcquireLockException("The team redaction lock is busy", failure);
            throw failure;
        }
    }
}

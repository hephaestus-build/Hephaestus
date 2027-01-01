package de.tum.cit.aet.hephaestus.reviews.review;

import de.tum.cit.aet.hephaestus.platform.tenancy.WorkspaceAgnostic;
import java.sql.Timestamp;
import java.time.Instant;
import java.util.Optional;
import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

/** The switch of Reviews of the current organization. It has a row only after its first change. */
@Repository
@RequiredArgsConstructor
@WorkspaceAgnostic("The switch covers every workspace of one organization")
class ReviewSwitchRepository {
    private static final String LOCK_KEY = "hashtextextended('review-switch:' || current_organization()::text, 0)";

    private final JdbcClient jdbc;

    /** @param timesOff how often Reviews were turned off */
    record Switch(boolean enabled, long timesOff) {}

    @Transactional(readOnly = true)
    public Switch read() {
        return jdbc.sql("""
                        SELECT enabled, off_count FROM review_organization WHERE organization_id = current_organization()
                        """)
                .query((row, _) -> new Switch(row.getBoolean("enabled"), row.getLong("off_count")))
                .optional()
                .orElse(new Switch(true, 0));
    }

    @Transactional(readOnly = true)
    public boolean readOrganization() {
        return read().enabled();
    }

    /** When Reviews were last turned off, by the clock of the database. Empty when they never were. */
    @Transactional(readOnly = true)
    public Optional<Instant> lastOff() {
        return jdbc.sql("""
                        SELECT off_at FROM review_organization
                        WHERE organization_id = current_organization() AND off_at IS NOT NULL
                        """).query(Timestamp.class).optional().map(Timestamp::toInstant);
    }

    /** The switch does not change until the running transaction ends. */
    @Transactional(propagation = Propagation.MANDATORY)
    public void hold() {
        jdbc.sql("SELECT true FROM pg_advisory_xact_lock_shared(" + LOCK_KEY + ")")
                .query(Boolean.class)
                .single();
    }

    /** Waits for each start and each send that read the switch and is not recorded yet. */
    @Transactional(propagation = Propagation.MANDATORY)
    public void lock() {
        jdbc.sql("SELECT true FROM pg_advisory_xact_lock(" + LOCK_KEY + ")")
                .query(Boolean.class)
                .single();
    }

    /** The caller holds the lock, so the time is after the start of each Review that ends because of it. */
    @Transactional(propagation = Propagation.MANDATORY)
    public void changeOrganization(boolean enabled) {
        jdbc.sql("""
                        INSERT INTO review_organization AS o (organization_id, enabled, off_count, off_at)
                        VALUES (current_organization(), :enabled, CASE WHEN :enabled THEN 0 ELSE 1 END,
                                CASE WHEN :enabled THEN NULL ELSE clock_timestamp() END)
                        ON CONFLICT (organization_id) DO UPDATE SET enabled = EXCLUDED.enabled,
                            off_count = o.off_count + CASE WHEN o.enabled AND NOT EXCLUDED.enabled THEN 1 ELSE 0 END,
                            off_at = coalesce(EXCLUDED.off_at, o.off_at)
                        """).param("enabled", enabled).update();
    }
}

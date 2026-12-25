package de.tum.cit.aet.hephaestus.platform.persistence;

import javax.sql.DataSource;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.jdbc.core.JdbcTemplate;

/**
 * The oldest release that this release upgrades from ({@code docs/admin/compatibility-policy.mdx}). A database with
 * migration history must hold the newest change set of that release. If it does not, the migrate run refuses it before
 * Liquibase reads the history, and nothing changes. A database without history is a new install.
 *
 * <p>{@code scripts/check-changelog-compatibility.ts} reads these constants and requires the latest release tag to
 * hold {@link #FILE}, or a baseline with {@link #ID}. The release upgrade test starts from {@link #RELEASE} until 1.0.0.
 */
final class UpgradeFloor {

    private static final Logger log = LoggerFactory.getLogger(UpgradeFloor.class);

    static final String RELEASE = "1.0.0-rc.31";
    static final String FILE = "db/changelog/next/20261218161002-fix-private-answer-fails-on-revoked-team-evidence.xml";
    static final String ID = "1797610202665-2";
    private static final String AUTHOR = "hephaestus";

    private UpgradeFloor() {}

    static void check(DataSource session) {
        var history = new JdbcTemplate(session);
        if (!Boolean.TRUE.equals(
                        history.queryForObject("SELECT to_regclass('databasechangelog') IS NOT NULL", Boolean.class))
                || !Boolean.TRUE.equals(
                        history.queryForObject("SELECT EXISTS (SELECT 1 FROM databasechangelog)", Boolean.class))
                || Boolean.TRUE.equals(history.queryForObject(
                        "SELECT EXISTS (SELECT 1 FROM databasechangelog WHERE id = ? AND author = ? AND filename = ?)",
                        Boolean.class,
                        ID,
                        AUTHOR,
                        FILE))) {
            return;
        }
        String message = "This database is on a release before " + RELEASE
                + ". The upgrade changed nothing. Upgrade to " + RELEASE + " first, then to this release.";
        // Logs name an exception by its class only, so the operator reads the refusal in this line.
        log.atError()
                .addKeyValue("event.name", "database.migration.below_upgrade_floor")
                .log(message);
        throw new IllegalStateException(message);
    }
}

package de.tum.cit.aet.hephaestus.testconfig;

import de.tum.cit.aet.hephaestus.platform.web.PublicApiUrls;
import org.jspecify.annotations.Nullable;
import org.springframework.jdbc.core.JdbcTemplate;

/**
 * The public address that the test database belongs to. A server stores its address at the start, and the cleanup of the
 * database removes it, so a test in which the server changes something at a provider stores it again.
 */
public final class PublicAddressRows {

    private PublicAddressRows() {}

    /** The database belongs to this server, so it may change something at a provider. */
    public static void belongTo(JdbcTemplate jdbc, PublicApiUrls urls) {
        store(jdbc, urls.originUri("").toString());
    }

    /** The database belongs to the server at {@code address}, and no hold is set. */
    public static void store(JdbcTemplate jdbc, String address) {
        jdbc.update("""
                INSERT INTO instance_settings(id, silent_mode_engaged, public_address, version)
                VALUES (1, TRUE, ?, 0)
                ON CONFLICT (id) DO UPDATE SET public_address = EXCLUDED.public_address,
                    public_address_confirmed_at = NULL, provider_changes_held = FALSE,
                    version = instance_settings.version + 1
                """, address);
    }

    /** An instance admin confirmed the move to this server. */
    public static void confirmMove(JdbcTemplate jdbc, PublicApiUrls urls) {
        belongTo(jdbc, urls);
        jdbc.update("UPDATE instance_settings SET public_address_confirmed_at = now() WHERE id = 1");
    }

    /** An instance admin holds the changes at providers. */
    public static void hold(JdbcTemplate jdbc) {
        jdbc.update("UPDATE instance_settings SET provider_changes_held = TRUE WHERE id = 1");
    }

    /** As after an upgrade that finds a recorded webhook: no address is stored, and nothing is held. */
    public static void becomeUndecided(JdbcTemplate jdbc, PublicApiUrls urls) {
        belongTo(jdbc, urls);
        jdbc.update("UPDATE instance_settings SET public_address = NULL WHERE id = 1");
    }

    public static @Nullable String stored(JdbcTemplate jdbc) {
        return jdbc.queryForObject("SELECT public_address FROM instance_settings WHERE id = 1", String.class);
    }
}

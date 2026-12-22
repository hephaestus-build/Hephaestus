package de.tum.cit.aet.hephaestus.testconfig;

import de.tum.cit.aet.hephaestus.platform.web.PublicApiUrls;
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
}

package de.tum.cit.aet.hephaestus.testconfig;

import org.springframework.jdbc.core.JdbcTemplate;

/** The one row of silent mode. Without it silent mode is on, so a test in which something is sent turns it off. */
public final class SilentModeRows {

    private SilentModeRows() {}

    public static void turnOff(JdbcTemplate jdbc) {
        set(jdbc, false);
    }

    public static void turnOn(JdbcTemplate jdbc) {
        set(jdbc, true);
    }

    public static void set(JdbcTemplate jdbc, boolean engaged) {
        jdbc.update("""
                INSERT INTO silent_mode (id, engaged) VALUES (1, ?)
                ON CONFLICT (id) DO UPDATE SET engaged = EXCLUDED.engaged, revision = gen_random_uuid()
                """, engaged);
    }

    /** The state of a database that has never stored silent mode. */
    public static void remove(JdbcTemplate jdbc) {
        jdbc.update("DELETE FROM silent_mode WHERE id = 1");
    }

    public static boolean exists(JdbcTemplate jdbc) {
        return Boolean.TRUE.equals(
                jdbc.queryForObject("SELECT EXISTS (SELECT 1 FROM silent_mode WHERE id = 1)", Boolean.class));
    }

    public static boolean isOn(JdbcTemplate jdbc) {
        return !Boolean.FALSE.equals(jdbc.queryForObject(
                "SELECT COALESCE((SELECT engaged FROM silent_mode WHERE id = 1), TRUE)", Boolean.class));
    }
}

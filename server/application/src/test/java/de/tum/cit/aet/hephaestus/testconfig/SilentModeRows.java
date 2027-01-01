package de.tum.cit.aet.hephaestus.testconfig;

/** The organization’s silent mode. Without it silent mode is on, so a test in which something is sent turns it off. */
public final class SilentModeRows {

    private SilentModeRows() {}

    public static void turnOff(FixtureSql fixture) {
        set(fixture, false);
    }

    public static void turnOn(FixtureSql fixture) {
        set(fixture, true);
    }

    public static void set(FixtureSql fixture, boolean engaged) {
        fixture.write(jdbc -> jdbc.update("""
                INSERT INTO silent_mode (organization_id, engaged) VALUES (current_organization(), ?)
                ON CONFLICT (organization_id) DO UPDATE SET engaged = EXCLUDED.engaged, revision = gen_random_uuid()
                """, engaged));
    }

    /** The state of a database that has never stored silent mode. */
    public static void remove(FixtureSql fixture) {
        fixture.write(jdbc -> jdbc.update("DELETE FROM silent_mode WHERE organization_id = current_organization()"));
    }

    public static boolean exists(FixtureSql fixture) {
        return fixture.read(jdbc -> Boolean.TRUE.equals(jdbc.queryForObject(
                "SELECT EXISTS (SELECT 1 FROM silent_mode WHERE organization_id = current_organization())",
                Boolean.class)));
    }

    public static boolean isOn(FixtureSql fixture) {
        return fixture.read(jdbc -> !Boolean.FALSE.equals(jdbc.queryForObject(
                "SELECT COALESCE((SELECT engaged FROM silent_mode WHERE organization_id = current_organization()), TRUE)",
                Boolean.class)));
    }
}

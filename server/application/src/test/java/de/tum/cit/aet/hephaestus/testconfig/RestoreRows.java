package de.tum.cit.aet.hephaestus.testconfig;

/** Install a recovery hold for a test that calls an adapter directly. */
public final class RestoreRows {
    private RestoreRows() {}

    public static void turnOn(FixtureSql fixture) {
        set(fixture, true);
    }

    public static void turnOff(FixtureSql fixture) {
        set(fixture, false);
    }

    public static void set(FixtureSql fixture, boolean held) {
        if (!held) {
            fixture.write(jdbc -> jdbc.update("DELETE FROM restore_barrier WHERE id = 1"));
            return;
        }
        fixture.write(jdbc -> jdbc.update("""
                INSERT INTO restore_barrier (id, held_since) VALUES (1,clock_timestamp())
                ON CONFLICT (id) DO UPDATE SET held_since=clock_timestamp(), lifted_at=NULL, lift_counts=NULL,
                   raised_for_restore_point=NULL
                """));
    }

    public static boolean isOn(FixtureSql fixture) {
        return fixture.read(jdbc -> Boolean.TRUE.equals(jdbc.queryForObject(
                "SELECT EXISTS (SELECT 1 FROM restore_barrier WHERE held_since IS NOT NULL AND lifted_at IS NULL)",
                Boolean.class)));
    }
}

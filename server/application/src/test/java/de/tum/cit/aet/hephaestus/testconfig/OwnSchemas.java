package de.tum.cit.aet.hephaestus.testconfig;

/**
 * SQL on every schema that holds tables of the application: {@code public}, and one for each tool. It names the schemas
 * that are left out, so a check sees a new schema without a change here. Each text has a space at both ends, because a
 * text block has none where it ends.
 */
public final class OwnSchemas {
    /**
     * The extension owns {@code partman}, and the operator's setup owns {@code monitoring} and {@code diagnosis}. Only
     * functions of the owner reach the two queues in {@code lifecycle_private}.
     */
    public static final String OIDS = " (SELECT oid FROM pg_namespace WHERE nspname NOT LIKE 'pg\\_%'"
            + " AND nspname NOT IN ('information_schema', 'partman', 'monitoring', 'diagnosis', 'lifecycle_private')) ";

    private OwnSchemas() {}

    /** The name of the {@code pg_class} row {@code alias}: with its schema, unless that is {@code public}. */
    public static String name(String alias) {
        return " CASE WHEN " + alias + ".relnamespace = 'public'::regnamespace THEN " + alias + ".relname::text ELSE "
                + alias + ".relnamespace::regnamespace || '.' || " + alias + ".relname END ";
    }
}

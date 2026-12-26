package de.tum.cit.aet.hephaestus.testconfig;

import org.springframework.jdbc.core.JdbcTemplate;

/**
 * What the instance says about its operator, in the one settings row. A class that stores it takes {@link #LOCK} and
 * clears it after each test, because an instance starts without a statement.
 */
public final class OperatorStatementRows {

    public static final String LOCK = "the operator statement of the instance";

    private OperatorStatementRows() {}

    /** The operator is Example University, with these support resources. */
    public static void store(JdbcTemplate jdbc, String supportResources) {
        jdbc.update("""
                INSERT INTO instance_settings(id, silent_mode_engaged, version, operator_name, operator_statement_url,
                    operator_not_employer, support_resources)
                VALUES (1, TRUE, 0, 'Example University', 'https://example.org/operator', TRUE, ?)
                ON CONFLICT (id) DO UPDATE SET operator_name = EXCLUDED.operator_name,
                    operator_statement_url = EXCLUDED.operator_statement_url,
                    operator_not_employer = EXCLUDED.operator_not_employer,
                    support_resources = EXCLUDED.support_resources, version = instance_settings.version + 1
                """, supportResources);
    }

    public static void clear(JdbcTemplate jdbc) {
        jdbc.update("""
                UPDATE instance_settings SET operator_name = NULL, operator_statement_url = NULL,
                    operator_not_employer = FALSE, support_resources = NULL, version = version + 1
                WHERE id = 1 AND (operator_name IS NOT NULL OR support_resources IS NOT NULL)
                """);
    }
}

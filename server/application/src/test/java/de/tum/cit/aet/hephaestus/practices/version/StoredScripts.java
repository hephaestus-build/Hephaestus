package de.tum.cit.aet.hephaestus.practices.version;

import static org.assertj.core.api.Assertions.assertThat;

import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.support.TransactionTemplate;

/** Gives a stored version the script that a release before workflows saved. No save takes one any more. */
public final class StoredScripts {
    private StoredScripts() {}

    public static void store(
            JdbcTemplate jdbc, TransactionTemplate transactions, long workspace, long version, String script) {
        transactions.executeWithoutResult(ignored -> {
            jdbc.execute("SET LOCAL session_replication_role = 'replica'");
            assertThat(jdbc.update(
                            "UPDATE practice_version SET definition = jsonb_set(definition, '{script}', to_jsonb(?::text)),"
                                    + " workflow_version_id = NULL, workflow_practice_key = NULL"
                                    + " WHERE workspace_id = ? AND id = ?",
                            script,
                            workspace,
                            version))
                    .isOne();
        });
    }
}

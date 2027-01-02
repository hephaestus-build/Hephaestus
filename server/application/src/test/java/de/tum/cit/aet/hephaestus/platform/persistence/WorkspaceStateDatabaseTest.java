package de.tum.cit.aet.hephaestus.platform.persistence;

import static de.tum.cit.aet.hephaestus.platform.persistence.PracticeDatabase.execute;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import org.junit.jupiter.api.Tag;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

/** What the tables themselves refuse, whichever statement writes the row. */
@Tag("database")
class WorkspaceStateDatabaseTest {
    @ParameterizedTest
    @CsvSource(
            delimiter = '|',
            value = {
                "ck_membership_joined | UPDATE membership SET joined_at = NULL WHERE account_id = 992107",
                "ck_workspace_stopped | UPDATE workspace SET deletion_requested_at = now() WHERE id = 992101",
                "ck_workspace_stopped | UPDATE workspace SET closing_at = now() WHERE id = 992101"
            })
    void shouldRefuseAStateThatContradictsItself(String constraint, String change) throws Exception {
        var database = PracticeDatabase.withHistory("prod");
        assertThatThrownBy(() -> execute(database, change)).hasMessageContaining(constraint);
        var possible = change.replace(
                " WHERE",
                change.startsWith("UPDATE membership") ? ",left_at = now() WHERE" : ",status = 'SUSPENDED' WHERE");
        assertThat(possible).isNotEqualTo(change);
        execute(database, possible);
    }
}

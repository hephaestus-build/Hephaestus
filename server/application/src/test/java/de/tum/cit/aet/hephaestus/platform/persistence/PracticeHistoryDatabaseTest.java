package de.tum.cit.aet.hephaestus.platform.persistence;

import static de.tum.cit.aet.hephaestus.platform.persistence.PracticeDatabase.column;
import static de.tum.cit.aet.hephaestus.platform.persistence.PracticeDatabase.execute;
import static de.tum.cit.aet.hephaestus.platform.persistence.PracticeDatabase.withHistory;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.sql.SQLException;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;

@Tag("database")
class PracticeHistoryDatabaseTest {
    private static final String RESULT = "00000000-0000-0000-0000-000000992141";

    @ParameterizedTest
    @ValueSource(strings = {"prod", "dev"})
    void shouldEnforceTenantAndEvidenceConstraints(String context) throws Exception {
        var database = withHistory(context);
        assertThatThrownBy(() ->
                        execute(database, "DELETE FROM membership WHERE workspace_id=992101 AND account_id=992106"))
                .rootCause()
                .isInstanceOfSatisfying(
                        SQLException.class,
                        error -> assertThat(error.getSQLState()).isEqualTo("23001"));
        assertThatThrownBy(() -> execute(
                        database,
                        "INSERT INTO"
                                + " review_check(id,workspace_id,review_id,practice_id,practice_version_id,item_id,item_kind,revision,about_account_id,about_role,outcome,summary,evidence_version,recorded_at)"
                                + " SELECT"
                                + " gen_random_uuid(),workspace_id,review_id,practice_id,practice_version_id,item_id,item_kind,revision,about_account_id,about_role,outcome,summary,0,recorded_at"
                                + " FROM review_check WHERE id='"
                                + RESULT + "'"))
                .hasRootCauseInstanceOf(SQLException.class)
                .hasMessageContaining("evidence version 1");
        assertThatThrownBy(() -> execute(
                        database,
                        "INSERT INTO"
                                + " evidence(id,workspace_id,check_id,ordinal,use,source,quote,digest)"
                                + " VALUES(gen_random_uuid(),992201,'"
                                + RESULT + "',90,'CLAIM','scm.pull-request.core','x','x')"))
                .rootCause()
                .isInstanceOfSatisfying(
                        SQLException.class,
                        error -> assertThat(error.getSQLState()).isEqualTo("23503"));
    }

    @ParameterizedTest
    @ValueSource(strings = {"prod", "dev"})
    void shouldPreserveImmutableConsentFacts(String context) throws Exception {
        var database = withHistory(context);
        assertThat(column(
                        database,
                        "SELECT account_id || '|' || purpose || '|' || granted || '|' || mechanism || '|' ||"
                                + " notice_version FROM consent_decision WHERE id=992251"))
                .containsExactly("992106|PRIVACY_NOTICE_ACKNOWLEDGEMENT|true|ACCOUNT_SETTINGS|2026-08-30");
        assertThatThrownBy(() -> execute(database, "UPDATE consent_decision SET granted=false WHERE id=992251"))
                .rootCause()
                .isInstanceOfSatisfying(
                        SQLException.class,
                        error -> assertThat(error.getSQLState()).isEqualTo("55000"));
    }

    @ParameterizedTest
    @ValueSource(strings = {"prod", "dev"})
    void shouldRejectInvalidReadbackWithoutChangingPostedCopies(String context) throws Exception {
        var database = withHistory(context);
        assertThatThrownBy(() -> execute(
                        database,
                        "UPDATE comment_placement SET readback='NOT_A_READBACK' WHERE"
                                + " copy_id='00000000-0000-0000-0000-000000992171'"))
                .rootCause()
                .isInstanceOfSatisfying(
                        SQLException.class,
                        error -> assertThat(error.getSQLState()).isEqualTo("23514"));
        assertThat(column(
                        database,
                        "SELECT state || '|' || external_ref FROM comment_placement WHERE"
                                + " copy_id='00000000-0000-0000-0000-000000992171'"))
                .containsExactly("POSTED|provider:123");
    }

    @ParameterizedTest
    @CsvSource(
            value = {
                "prod,CATALOG_PRACTICE,992101",
                "dev,CATALOG_PRACTICE,992101",
                "prod,WORKSPACE_ROLE,NULL",
                "dev,WORKSPACE_ROLE,NULL",
                "prod,UNKNOWN,992101",
                "dev,UNKNOWN,992101"
            },
            nullValues = "NULL")
    void shouldRejectAuditEntriesOutsideTheirDeclaredScope(
            String context, String entityType, @Nullable Long workspaceId) throws Exception {
        var database = withHistory(context);
        String scope = workspaceId == null ? "NULL" : workspaceId.toString();
        assertThatThrownBy(() -> execute(database, """
            INSERT INTO config_audit_event(id,workspace_id,actor_kind,entity_type,entity_id,action,
                changed_keys,old_value,new_value,occurred_at)
            VALUES(995908,%s,'SYSTEM','%s','scope-check','CREATED',ARRAY['name'],'{}','{}',now())
            """.formatted(scope, entityType)))
                .rootCause()
                .isInstanceOf(SQLException.class)
                .extracting(error -> ((SQLException) error).getSQLState())
                .isEqualTo("23514");
    }
}

package de.tum.cit.aet.hephaestus.accounts.privacy.consent;

import static org.assertj.core.api.Assertions.assertThat;

import de.tum.cit.aet.hephaestus.testconfig.NativeOrganization;
import de.tum.cit.aet.hephaestus.testconfig.PostgreSQLTestContainer;
import java.nio.file.Files;
import java.nio.file.Path;
import java.sql.DriverManager;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

@Tag("database")
class ResearchEligibilityDatabaseTest {
    @Test
    void shouldListOnlyActiveAccountsWhoseLatestAnswerAllowsThisOrganizationAndShowTheirAiChoice() throws Exception {
        var guide = Files.readString(Path.of("../../docs/admin/research-program.mdx"));
        var blocks = guide.split("```sql\n", -1);
        assertThat(blocks).hasSize(2);
        var query = blocks[1].split("\n```", 2)[0];
        assertThat(query).contains("d.notice_version = '" + ConsentService.WORDING_VERSION + "'");

        var database = PostgreSQLTestContainer.createMigratedDatabase("research_eligibility");
        NativeOrganization.seed(database);
        var app = PostgreSQLTestContainer.asApplication(database);
        try (var connection =
                        DriverManager.getConnection(NativeOrganization.jdbcUrl(app), app.username(), app.password());
                var statement = connection.createStatement()) {
            statement.execute("""
                    INSERT INTO account(id, display_name, status, ai_choice, ai_choice_at) VALUES
                    (11, 'Granted', 'ACTIVE', 'IN_HOUSE_ONLY', now()),
                    (12, 'Withdrawn', 'ACTIVE', 'CLOUD', now()),
                    (13, 'Old wording', 'ACTIVE', 'CLOUD', now()),
                    (14, 'No answer', 'ACTIVE', NULL, NULL),
                    (15, 'AI off', 'ACTIVE', 'NO_AI', now()),
                    (16, 'Being deleted', 'DELETING', 'CLOUD', now()),
                    (17, 'Deleted', 'DELETED', NULL, NULL),
                    (18, 'Another organization', 'ACTIVE', 'CLOUD', now())
                    """);
            try (var decisions = connection.prepareStatement("""
                    INSERT INTO consent_decision
                        (id, account_id, purpose, granted, mechanism, notice_version, occurred_at, research_organization)
                    SELECT id, person, 'RESEARCH_PARTICIPATION', granted, 'ACCOUNT_SETTINGS',
                           CASE WHEN id = 4 THEN '2020-01-01' ELSE ? END, now(),
                           CASE WHEN id = 9 THEN 'Other' ELSE 'Study' END
                    FROM (VALUES (1, 11, true), (2, 12, true), (3, 12, false), (4, 13, true),
                                 (5, 15, true), (6, 16, true), (7, 17, true), (8, 18, true), (9, 18, true))
                        AS facts(id, person, granted)
                    """)) {
                decisions.setString(1, ConsentService.WORDING_VERSION);
                decisions.executeUpdate();
            }
            statement.execute("SET hephaestus.research_organization = 'Study'");
            connection.setReadOnly(true);
            try (var rows = statement.executeQuery(query)) {
                assertThat(rows.next()).isTrue();
                assertThat(rows.getLong("account_id")).isEqualTo(11);
                assertThat(rows.getString("ai_choice")).isEqualTo("IN_HOUSE_ONLY");
                assertThat(rows.next()).isTrue();
                assertThat(rows.getLong("account_id")).isEqualTo(15);
                assertThat(rows.getString("ai_choice")).isEqualTo("NO_AI");
                assertThat(rows.next()).isFalse();
            }
        }
    }
}

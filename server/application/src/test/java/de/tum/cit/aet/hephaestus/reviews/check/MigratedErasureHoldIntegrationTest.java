package de.tum.cit.aet.hephaestus.reviews.check;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.doReturn;

import de.tum.cit.aet.hephaestus.mentoring.integrations.slack.item.ThreadItemSource;
import de.tum.cit.aet.hephaestus.platform.persistence.PracticeMigrationFixture;
import de.tum.cit.aet.hephaestus.testconfig.PostgreSQLTestContainer;
import de.tum.cit.aet.hephaestus.testconfig.PostgreSQLTestContainer.TestDatabase;
import de.tum.cit.aet.hephaestus.testconfig.TestAsyncConfiguration;
import de.tum.cit.aet.hephaestus.testconfig.TestSecurityConfig;
import de.tum.cit.aet.hephaestus.work.evidence.SourceUsePurpose;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.annotation.Import;
import org.springframework.core.io.ClassPathResource;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.annotation.DirtiesContext;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.context.bean.override.mockito.MockitoSpyBean;

/**
 * The server of this release reads a database whose upgrade met an open erasure, before the next pass of the erasure.
 * The earlier release held a check also by the job that the erasure froze. The upgrade drops the jobs.
 */
@SpringBootTest
@ActiveProfiles("test")
@Import({TestSecurityConfig.class, TestAsyncConfiguration.class})
@Tag("integration")
@DirtiesContext(classMode = DirtiesContext.ClassMode.AFTER_CLASS)
class MigratedErasureHoldIntegrationTest {
    private static final long WORKSPACE = 981700;
    private static final UUID REQUEST = UUID.fromString("00000000-0000-4000-8000-000000981796");
    private static final UUID FROZEN = UUID.fromString("00000000-0000-4000-8000-000000981719");
    private static final UUID NAMES_THE_ERASED_PERSON = UUID.fromString("00000000-0000-4000-8000-000000981720");
    private static final TestDatabase DATABASE = upgraded();

    @Autowired
    private CheckSourceAuthorization reader;

    @Autowired
    private JdbcTemplate jdbc;

    @MockitoSpyBean
    private ThreadItemSource threads;

    @DynamicPropertySource
    static void readTheUpgradedDatabase(DynamicPropertyRegistry registry) {
        registry.add("spring.liquibase.enabled", () -> false);
        registry.add("spring.datasource.url", DATABASE::jdbcUrl);
        registry.add("spring.datasource.username", DATABASE::username);
        registry.add("spring.datasource.password", DATABASE::password);
    }

    /** The thread is readable in Slack, so only the erasure can withhold its checks. */
    @BeforeEach
    void theThreadIsReadable() {
        doReturn(true).when(threads).permits(any(), any());
        doReturn(true).when(threads).permits(any(), any(), any());
    }

    @Test
    void shouldWithholdTheResultsOfAnOpenErasureAfterItsJobsAreGone() {
        for (String state : List.of("ERASING", "FAILED")) {
            jdbc.update("UPDATE person_data_request SET state = ? WHERE id = ?", state, REQUEST);
            assertThat(readable()).as("while the erasure is %s", state).isEmpty();
        }

        // Without the erased person, only the frozen row holds a check. The other one is held by whom the copy names.
        jdbc.update("DELETE FROM identity_restriction WHERE active_request_id = ?", REQUEST);
        assertThat(readable()).containsExactly(NAMES_THE_ERASED_PERSON);

        // Nothing else withholds them.
        jdbc.update("DELETE FROM person_data_request WHERE id = ?", REQUEST);
        assertThat(readable()).containsExactly(FROZEN, NAMES_THE_ERASED_PERSON);
    }

    private List<UUID> readable() {
        return List.of(FROZEN, NAMES_THE_ERASED_PERSON).stream()
                .filter(id -> reader.permitsHistory(WORKSPACE, id, SourceUsePurpose.OPERATOR_EVIDENCE_REVIEW))
                .toList();
    }

    private static TestDatabase upgraded() {
        String name = "migrated_erasure_hold";
        try {
            var database = PostgreSQLTestContainer.createDatabase(name);
            PracticeMigrationFixture.upgradeBefore(database, "prod", "-feat-runtime.xml");
            PracticeMigrationFixture.execute(
                    database,
                    new ClassPathResource("db/cutover-seeds/check-rows.seed.sql")
                            .getContentAsString(StandardCharsets.UTF_8));
            // The second check has an erased receipt, and the first one a repository that the workspace does not
            // have. Each would withhold it by itself. The server reads the copied people only of a judged item.
            PracticeMigrationFixture.execute(database, """
                    DELETE FROM person_evidence_copy WHERE id = '00000000-0000-4000-8000-000000981794';
                    SET session_replication_role = replica;
                    UPDATE review_item SET state = 'JUDGED' WHERE review_id IN
                        ('00000000-0000-4000-8000-000000981709', '00000000-0000-4000-8000-000000981710');
                    UPDATE person_evidence_copy SET payload = payload - 'repositories'
                    WHERE id = '00000000-0000-4000-8000-000000981791';
                    RESET session_replication_role;
                    UPDATE workspace SET status = 'ACTIVE' WHERE id = 981700;
                    INSERT INTO identity_provider (type, server_url)
                    SELECT 'GITHUB', 'https://github.com' WHERE NOT EXISTS (
                        SELECT FROM identity_provider WHERE type = 'GITHUB' AND server_url = 'https://github.com');
                    INSERT INTO person_data_request (id, state, created_at, expires_at, version, counts_json,
                        completed_json, selections_json)
                    VALUES ('%s', 'ERASING', now(), now() + interval '1 day', 1, '{}', '{}', '{
                        "review_check": {"rows": [{"columns": {"id": "%s", "workspace_id": 981700}}]},
                        "review_job": {"rows": [{"columns": {"id": "00000000-0000-4000-8000-000000981771"}}]},
                        "person_evidence_copy": {"rows": [
                            {"columns": {"job_id": "00000000-0000-4000-8000-000000981771"}}]}}');
                    INSERT INTO identity_restriction (id, provider_id, provider_user_key, provider_team_id, kind,
                        active_request_id)
                    SELECT gen_random_uuid(), id, 'named', '', 'ERASED', '%s'
                    FROM identity_provider WHERE type = 'GITHUB' AND server_url = 'https://github.com';
                    """.formatted(REQUEST, FROZEN, REQUEST));
            PostgreSQLTestContainer.applyDatabaseRoles(name);
            PostgreSQLTestContainer.runDatabaseMigration(PostgreSQLTestContainer.asOwner(database), "prod");
            // The rows name a thread that Slack does not hold, so the upgrade removed its item, and a source that no
            // review reads. Each would withhold both checks after the erasure too.
            PracticeMigrationFixture.execute(database, """
                    SET session_replication_role = replica;
                    UPDATE item SET removed_at = NULL, source_tool = 'SLACK' WHERE workspace_id = 981700;
                    UPDATE review_check SET source_kinds = '{slack.conversation.thread}' WHERE id = '%s';
                    RESET session_replication_role;
                    """.formatted(NAMES_THE_ERASED_PERSON));
            return PostgreSQLTestContainer.asApplication(database);
        } catch (Exception failure) {
            throw new IllegalStateException("The database was not upgraded", failure);
        }
    }
}

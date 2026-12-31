package de.tum.cit.aet.hephaestus.reviews.result;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.doReturn;

import de.tum.cit.aet.hephaestus.accounts.privacy.PersonDataRequest;
import de.tum.cit.aet.hephaestus.accounts.privacy.PersonDataService;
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
 * The server of this release reads a database whose upgrade met an open erasure. The earlier release withheld each
 * result of a job that the erasure froze. The upgrade drops the jobs. The person is an admin of the workspace who asked for
 * reviews of a developer's work: the results are about the developer, and no copy names the admin.
 */
@SpringBootTest
@ActiveProfiles("test")
@Import({TestSecurityConfig.class, TestAsyncConfiguration.class})
@Tag("integration")
@DirtiesContext(classMode = DirtiesContext.ClassMode.AFTER_CLASS)
class MigratedErasureHoldIntegrationTest {
    private static final long WORKSPACE = 981700;
    private static final UUID REQUEST = UUID.fromString("00000000-0000-4000-8000-000000981796");
    private static final UUID OF_A_COPIED_JOB = UUID.fromString("00000000-0000-4000-8000-000000981719");
    private static final UUID OF_ITS_JOB = UUID.fromString("00000000-0000-4000-8000-000000981720");
    private static final UUID OF_THE_JOB_WITH_THE_ID_OF_ITS_REVIEW =
            UUID.fromString("00000000-0000-4000-8000-000000981721");
    private static final TestDatabase DATABASE = upgraded();

    @Autowired
    private ResultSourceAuthorization reader;

    @Autowired
    private PersonDataService personData;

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

    /** The thread is readable in Slack, so only the erasure can withhold its results. */
    @BeforeEach
    void theThreadIsReadable() {
        doReturn(true).when(threads).permits(any(), any());
        doReturn(true).when(threads).permits(any(), any(), any());
    }

    @Test
    void shouldWithholdTheResultsOfAFrozenJobUntilTheErasureCompletesAndNotDeleteThem() {
        assertThat(jdbc.queryForList("""
                SELECT jsonb_array_elements_text(held_results_json::jsonb)::uuid FROM person_data_request
                WHERE id = ? ORDER BY 1
                """, UUID.class, REQUEST))
                .containsExactly(OF_A_COPIED_JOB, OF_ITS_JOB, OF_THE_JOB_WITH_THE_ID_OF_ITS_REVIEW);
        for (String state : List.of("FAILED", "ERASING")) {
            jdbc.update("UPDATE person_data_request SET state = ? WHERE id = ?", state, REQUEST);
            assertThat(readable()).as("while the erasure is %s", state).isEmpty();
        }

        personData.run(REQUEST);

        var receipt = personData.get(REQUEST).request();
        assertThat(receipt.getState())
                .as("erasure failure: %s", receipt.getFailureCode())
                .isEqualTo(PersonDataRequest.State.COMPLETE);
        assertThat(receipt.getHeldResultsJson()).isNull();
        assertThat(jdbc.queryForObject("SELECT count(*) FROM review WHERE requested_by_id IS NOT NULL", Long.class))
                .as("the erasure reached the reviews that the person asked for")
                .isZero();
        assertThat(readable()).containsExactly(OF_A_COPIED_JOB, OF_ITS_JOB);
    }

    private List<UUID> readable() {
        return List.of(OF_A_COPIED_JOB, OF_ITS_JOB).stream()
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
                    new ClassPathResource("db/cutover-seeds/result-rows.seed.sql")
                            .getContentAsString(StandardCharsets.UTF_8));
            // An erased receipt would withhold the second result by itself.
            PracticeMigrationFixture.execute(database, """
                    DELETE FROM person_evidence_copy WHERE id = '00000000-0000-4000-8000-000000981794';
                    UPDATE workspace SET status = 'ACTIVE' WHERE id = 981700;
                    INSERT INTO identity_provider (type, server_url)
                    SELECT 'GITHUB', 'https://github.com' WHERE NOT EXISTS (
                        SELECT FROM identity_provider WHERE type = 'GITHUB' AND server_url = 'https://github.com');
                    INSERT INTO account (id, display_name, status) VALUES (981708, 'Asked', 'DELETING');
                    INSERT INTO membership (workspace_id, account_id, role) VALUES (981700, 981708, 'ADMIN');
                    UPDATE review SET requested_by_id = 981708
                    WHERE id IN ('00000000-0000-4000-8000-000000981709', '00000000-0000-4000-8000-000000981710',
                        '00000000-0000-4000-8000-000000981711');
                    INSERT INTO person_data_request (id, state, created_at, expires_at, version, counts_json,
                        completed_json, scope_json, selections_json)
                    SELECT '%1$s', 'ERASING', now(), now() + interval '1 day', 1, '{}', '{}', jsonb_build_object(
                        'accountId', 981708, 'identities', jsonb_build_array(jsonb_build_object('providerId', id,
                            'subject', 'asked', 'teamId', NULL)),
                        'userIds', '[]'::jsonb, 'conversationIds', '[]'::jsonb, 'outlineDocumentIds', '[]'::jsonb,
                        'scmArtifactIds', '[]'::jsonb, 'derivedJobIds', '[]'::jsonb, 'names', '[]'::jsonb,
                        'derivedResultIds', '[]'::jsonb)::text, '{
                        "review_job": {"rows": [{"columns": {"id": "00000000-0000-4000-8000-000000981772"}},
                            {"columns": {"id": "00000000-0000-4000-8000-000000981711"}}]},
                        "person_evidence_copy": {"rows": [
                            {"columns": {"job_id": "00000000-0000-4000-8000-000000981779"}}]}}'
                    FROM identity_provider WHERE type = 'GITHUB' AND server_url = 'https://github.com';
                    INSERT INTO identity_restriction (id, provider_id, provider_user_key, provider_team_id, kind,
                        active_request_id)
                    SELECT gen_random_uuid(), id, 'asked', '', 'ERASED', '%1$s'
                    FROM identity_provider WHERE type = 'GITHUB' AND server_url = 'https://github.com';
                    """.formatted(REQUEST));
            PostgreSQLTestContainer.applyDatabaseRoles(name);
            PostgreSQLTestContainer.migrateDatabase(PostgreSQLTestContainer.asOwner(database), "prod");
            return PostgreSQLTestContainer.asApplication(database);
        } catch (Exception failure) {
            throw new IllegalStateException("The database was not upgraded", failure);
        }
    }
}

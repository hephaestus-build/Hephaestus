package de.tum.cit.aet.hephaestus.mentoring.conversation;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import de.tum.cit.aet.hephaestus.accounts.privacy.PersonDataBundles;
import de.tum.cit.aet.hephaestus.accounts.privacy.spi.PersonScope;
import de.tum.cit.aet.hephaestus.mentoring.adapter.MentorCheckInPersonDataCatalog;
import de.tum.cit.aet.hephaestus.platform.persistence.PracticeMigrationFixture;
import de.tum.cit.aet.hephaestus.testconfig.PostgreSQLTestContainer;
import java.nio.charset.StandardCharsets;
import java.sql.Timestamp;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Objects;
import java.util.UUID;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import tools.jackson.databind.ObjectMapper;

/** The date line replaces the old instruction. A separate recap and the reader's thread stay in place. */
@Tag("database")
class WeeklyMessageMigrationTest {
    private static final String CHANGELOG = "-refactor-no-weekly-check-in.xml";
    private static final UUID MAIN = UUID.fromString("eb510000-0000-4000-8000-000000000001");

    @Test
    void shouldKeepTheOriginalExpiryAndSlackReferencesAndEndPendingRunsWithoutPosting() throws Exception {
        var owner = database();
        PracticeMigrationFixture.upgradeBefore(owner, "prod", CHANGELOG);
        var jdbc = new JdbcTemplate(new DriverManagerDataSource(owner.jdbcUrl(), owner.username(), owner.password()));
        jdbc.execute(file("seed"));
        assertThat(jdbc.queryForObject(
                        "SELECT count(*) FROM conversation_entry WHERE kind = 'DIGEST' AND conversation_id = ?",
                        Long.class,
                        MAIN))
                .isEqualTo(8L);

        PostgreSQLTestContainer.migrateDatabase(owner, "prod");
        jdbc.execute(file("expect"));

        var scope = new PersonScope(976002L, List.of(), List.of());
        var checkIns = new MentorCheckInPersonDataCatalog(new NamedParameterJdbcTemplate(jdbc), new ObjectMapper())
                .contributors()
                .getFirst();
        assertThat(PersonDataBundles.records(checkIns, checkIns.select(scope), scope))
                .singleElement()
                .satisfies(row -> {
                    assertThat(row.path("id").asString()).isEqualTo("eb510000-0000-4000-8000-000000000003");
                    assertThat(row.path("state").asString()).isEqualTo("PAUSED");
                });

        assertThat(jdbc.queryForList(
                        "SELECT e.seq FROM conversation_entry e WHERE e.conversation_id = ? AND "
                                + ConversationEntryRepository.SHOWN + " ORDER BY e.seq",
                        Long.class,
                        MAIN))
                .containsExactly(1L, 2L, 3L, 4L, 5L);
        assertThat(jdbc.queryForObject(
                        "SELECT created_at + make_interval(secs => ?) FROM conversation_entry WHERE conversation_id = ? AND seq = 1",
                        Timestamp.class,
                        Duration.ofDays(400).toSeconds(),
                        MAIN))
                .isEqualTo(Timestamp.from(Instant.parse("2027-11-16T09:00:00Z")));
        assertThat(jdbc.queryForList(
                        "SELECT q.seq FROM " + ConversationEntryRepository.POSTED
                                + " WHERE t.conversation_id = ? AND t.slack_ts = '1791795600.000001'",
                        Long.class,
                        MAIN))
                .containsExactly(1L);
        assertThatThrownBy(() -> jdbc.update(
                        "UPDATE conversation_entry SET kind = 'DIGEST' WHERE conversation_id = ? AND seq = 1", MAIN))
                .hasMessageContaining("chk_conversation_entry_kind");
    }

    @Test
    void shouldAcceptTheSeedAfterRetirement() throws Exception {
        var owner = database();
        PostgreSQLTestContainer.migrateDatabase(owner, "prod");
        var jdbc = new JdbcTemplate(new DriverManagerDataSource(owner.jdbcUrl(), owner.username(), owner.password()));
        jdbc.execute(file("seed"));
        jdbc.execute(file("expect"));
    }

    private static PostgreSQLTestContainer.TestDatabase database() {
        String name = "weekly_message_" + UUID.randomUUID().toString().replace("-", "");
        var database = PostgreSQLTestContainer.createDatabase(name);
        PostgreSQLTestContainer.applyDatabaseRoles(name);
        return PostgreSQLTestContainer.asOwner(database);
    }

    private static String file(String part) throws Exception {
        try (var input = Objects.requireNonNull(WeeklyMessageMigrationTest.class.getResourceAsStream(
                "/db/cutover-seeds/weekly-messages." + part + ".sql"))) {
            return new String(input.readAllBytes(), StandardCharsets.UTF_8);
        }
    }
}

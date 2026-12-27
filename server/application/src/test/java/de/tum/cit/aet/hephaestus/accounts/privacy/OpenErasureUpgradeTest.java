package de.tum.cit.aet.hephaestus.accounts.privacy;

import static org.assertj.core.api.Assertions.assertThat;

import de.tum.cit.aet.hephaestus.platform.persistence.PracticeMigrationFixture;
import de.tum.cit.aet.hephaestus.testconfig.PostgreSQLTestContainer;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.TreeMap;
import java.util.UUID;
import java.util.stream.Collectors;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.springframework.core.io.ClassPathResource;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import tools.jackson.databind.json.JsonMapper;

/**
 * A server refuses a request that names a store that it does not know. So a migration takes a store that the release
 * drops or renames out of the requests that are open at the upgrade. A store that is missing after it is no problem: the
 * next pass selects its rows.
 */
@Tag("database")
class OpenErasureUpgradeTest {
    @Test
    void shouldLeaveNoUnknownStoreInARequestThatIsOpenAtTheUpgradeAndKeepTheReceipts() throws Exception {
        var database = PostgreSQLTestContainer.createDatabase(
                "open_erasure_" + UUID.randomUUID().toString().replace("-", ""));
        // The baseline is the schema of the release, so this is the first change set after it.
        PracticeMigrationFixture.upgradeBefore(database, "prod", "-move-all.xml");
        var jdbc = new JdbcTemplate(
                new DriverManagerDataSource(database.jdbcUrl(), database.username(), database.password()));
        List<String> earlier = new ClassPathResource("person-data/stores-of-1.0.0-rc.31.txt")
                .getContentAsString(StandardCharsets.UTF_8)
                .lines()
                .filter(line -> !line.startsWith("#"))
                .toList();
        // Each receipt has a count of its own, so that a receipt under another name shows.
        var receipts = new TreeMap<String, Map<String, Object>>();
        for (String store : earlier)
            receipts.put(store, Map.of("count", receipts.size() + 1, "completedAt", "2026-12-18T00:00:00Z"));
        var mapper = JsonMapper.builder().build();
        jdbc.update(
                """
                INSERT INTO person_data_request(id, state, created_at, expires_at, version, selections_json,
                    counts_json, completed_json)
                SELECT gen_random_uuid(), state, now(), now() + interval '1 day', 1, ?, '{}', ?
                FROM (VALUES ('ERASING'), ('FAILED')) AS requests(state)
                """,
                mapper.writeValueAsString(earlier.stream()
                        .collect(Collectors.toMap(store -> store, store -> Map.of("rows", List.of())))),
                mapper.writeValueAsString(receipts));

        PostgreSQLTestContainer.migrateDatabase(database, "prod");

        var known = ErasureOrder.STEPS.stream().map(ErasureOrder.Step::store).toList();
        for (String state : List.of("ERASING", "FAILED")) {
            assertThat(jdbc.queryForList(
                            "SELECT jsonb_object_keys(selections_json::jsonb) FROM person_data_request WHERE state=?",
                            String.class,
                            state))
                    .as("the stores that a request in %s names", state)
                    .isSubsetOf(known);
            var kept = PersonDataStoreReceipt.read(
                    mapper,
                    Objects.requireNonNull(jdbc.queryForObject(
                            "SELECT completed_json FROM person_data_request WHERE state=?", String.class, state)));
            assertThat(kept.keySet()).as("its receipts").isSubsetOf(known);
            assertThat(earlier)
                    .filteredOn(known::contains)
                    .allSatisfy(store -> assertThat(kept.get(store))
                            .as("the receipt of %s", store)
                            .isEqualTo(mapper.convertValue(receipts.get(store), PersonDataStoreReceipt.class)));
        }
    }
}

package de.tum.cit.aet.hephaestus.accounts.privacy;

import static org.assertj.core.api.Assertions.assertThat;

import de.tum.cit.aet.hephaestus.organizations.workspaces.AbstractWorkspaceIntegrationTest;
import de.tum.cit.aet.hephaestus.testconfig.FixtureSql;
import de.tum.cit.aet.hephaestus.testconfig.PostgreSQLTestContainer;
import de.tum.cit.aet.hephaestus.testconfig.SqlRequestTrace;
import java.util.Objects;
import java.util.UUID;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.web.reactive.server.WebTestClient;

/** With no journal bucket configured, the journal stays in the database and no reply waits for a copy. */
@Tag("integration")
class PrivacyJournalWithoutBucketIntegrationTest extends AbstractWorkspaceIntegrationTest {

    @Autowired
    private ObjectProvider<PrivacyJournalObjectStore> bucket;

    @Autowired
    private SqlRequestTrace requests;

    @Autowired
    private WebTestClient client;

    @Autowired
    @FixtureSql.Rows
    private JdbcTemplate jdbc;

    /** The table owner, which row-level security does not limit. */
    private final JdbcTemplate owner = PostgreSQLTestContainer.ownerJdbc();

    @Test
    void shouldShipNothingAndAnswerAtOnceWhenNoBucketIsConfigured() {
        assertThat(bucket.getIfAvailable()).isNull();
        long account = Objects.requireNonNull(
                persistAccount("Journal without a bucket").getId());
        String token = "mock-jwt-member-" + account;
        client.post()
                .uri("/user/profile/goals")
                .headers(headers -> headers.setBearerAuth(token))
                .contentType(MediaType.APPLICATION_JSON)
                .bodyValue("""
                        {"words":"Delete this goal"}
                        """)
                .exchange()
                .expectStatus()
                .isOk()
                .expectBody(Void.class);
        var goal = Objects.requireNonNull(
                owner.queryForObject("SELECT id FROM learning_goal WHERE account_id = ?", UUID.class, account));

        var request = requests.measure(
                client,
                http -> http.delete()
                        .uri("/user/profile/goals/{id}?revision=1", goal)
                        .headers(headers -> headers.setBearerAuth(token))
                        .exchange()
                        .expectStatus()
                        .isOk()
                        .expectBody(Void.class)
                        .returnResult());

        // The request writes its fact and reads the journal for nothing: a reply that confirms a fact reads its row.
        var journal = request.sql().stream()
                .filter(sql -> sql.contains("privacy_journal"))
                .toList();
        assertThat(journal).singleElement().asString().startsWith("INSERT INTO privacy_journal");
        // The fact is recorded for a later restore, but it needs no copy and nothing ships it.
        assertThat(jdbc.queryForList("""
                SELECT requires_shipping OR shipped_at IS NOT NULL FROM privacy_journal
                WHERE kind = 'RECORD_DELETED' AND entry_id = ?
                """, Boolean.class, goal)).containsExactly(false);
    }
}

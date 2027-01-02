package de.tum.cit.aet.hephaestus.accounts.privacy;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import de.tum.cit.aet.hephaestus.organizations.workspaces.AbstractWorkspaceIntegrationTest;
import de.tum.cit.aet.hephaestus.testconfig.FixtureSql;
import de.tum.cit.aet.hephaestus.testconfig.PostgreSQLTestContainer;
import java.time.Duration;
import java.util.Objects;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.HttpStatus;
import org.springframework.http.HttpStatusCode;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.annotation.DirtiesContext;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.web.reactive.server.WebTestClient;
import tools.jackson.databind.ObjectMapper;

/**
 * An installation on an external database names its journal bucket with the documented settings, and the server's own
 * store writes each synchronous fact there before the reply. The gate holds that write at the S3 boundary.
 */
@Tag("integration")
// The context's store points at this class's bucket, which closes after the class.
@DirtiesContext(classMode = DirtiesContext.ClassMode.AFTER_CLASS)
class PrivacyJournalConfiguredBucketIntegrationTest extends AbstractWorkspaceIntegrationTest {

    private static final JournalMinio MINIO = start(JournalMinio::new);
    private static final JournalPutGate GATE = start(() -> new JournalPutGate(MINIO.endpoint()));

    @AfterAll
    static void closeTheBucket() throws Exception {
        GATE.close();
        MINIO.close();
    }

    @DynamicPropertySource
    static void journalBucket(DynamicPropertyRegistry registry) {
        registry.add("hephaestus.privacy.journal.s3.bucket", () -> JournalMinio.BUCKET);
        registry.add("hephaestus.privacy.journal.s3.prefix", () -> JournalMinio.PREFIX);
        registry.add(
                "hephaestus.privacy.journal.s3.endpoint", () -> GATE.endpoint().toString());
        registry.add("hephaestus.privacy.journal.s3.path-style", () -> "true");
        registry.add("hephaestus.privacy.journal.s3.access-key-id", () -> JournalMinio.JOURNAL_USER);
        registry.add("hephaestus.privacy.journal.s3.secret-access-key", () -> JournalMinio.JOURNAL_PASSWORD);
    }

    @Autowired
    private WebTestClient client;

    @Autowired
    @FixtureSql.Rows
    private JdbcTemplate jdbc;

    /** The table owner, which row-level security does not limit. */
    private final JdbcTemplate owner = PostgreSQLTestContainer.ownerJdbc();

    @Autowired
    private ObjectMapper mapper;

    @Test
    void shouldHoldTheReplyUntilTheConfiguredBucketStoresTheFact() throws Exception {
        long account =
                Objects.requireNonNull(persistAccount("Journal with a bucket").getId());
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

        CompletableFuture<HttpStatusCode> reply = CompletableFuture.supplyAsync(() -> client.delete()
                .uri("/user/profile/goals/{id}?revision=1", goal)
                .headers(headers -> headers.setBearerAuth(token))
                .exchange()
                .returnResult(Void.class)
                .getStatus());
        try {
            var put = GATE.awaitHeld(Duration.ofSeconds(30));
            assertThat(put).contains(goal + ".json");

            // The deletion and its fact are committed, and the reply waits for the copy.
            assertThatThrownBy(() -> reply.get(1, TimeUnit.SECONDS)).isInstanceOf(TimeoutException.class);
            assertThat(owner.queryForList(
                            "SELECT words FROM learning_goal WHERE account_id = ?", String.class, account))
                    .isEmpty();
            assertThat(shipped(goal)).isFalse();

            GATE.release();
            assertThat(reply.get(30, TimeUnit.SECONDS)).isEqualTo(HttpStatus.OK);
            assertThat(shipped(goal)).isTrue();
            // A restore replays the fact from its recovery references.
            var key = put.substring(put.indexOf(JournalMinio.PREFIX), put.indexOf(".json") + ".json".length());
            var stored = mapper.readTree(MINIO.object(key));
            assertThat(stored.path("organizationId").longValue())
                    .isEqualTo(fixtureSql.first().id());
            var marks = mapper.readTree(Objects.requireNonNull(owner.queryForObject(
                    "SELECT id_marks::text FROM privacy_journal WHERE entry_id = ?", String.class, goal)));
            assertThat(marks.path("account").longValue()).isGreaterThanOrEqualTo(account);
            assertThat(stored.path("idMarks")).isEqualTo(marks);
            assertThat(stored.path("entryId").asString()).isEqualTo(goal.toString());
            assertThat(stored.path("kind").asString()).isEqualTo("RECORD_DELETED");
            assertThat(stored.path("refs").path("recordId").asString()).isEqualTo(goal.toString());
        } finally {
            // A failed assertion must not leave the request waiting on the gate.
            GATE.release();
            reply.handle((status, failure) -> status).get(30, TimeUnit.SECONDS);
        }
    }

    private boolean shipped(UUID factId) {
        return Boolean.TRUE.equals(jdbc.queryForObject(
                "SELECT shipped_at IS NOT NULL FROM privacy_journal WHERE entry_id = ?", Boolean.class, factId));
    }

    private interface Start<T> {
        T get() throws Exception;
    }

    /** The bucket must answer before the context starts, because the store probes it when it is created. */
    private static <T> T start(Start<T> start) {
        try {
            return start.get();
        } catch (Exception failure) {
            throw new IllegalStateException("The journal bucket did not start", failure);
        }
    }
}

package de.tum.cit.aet.hephaestus.mentor.slack.interactivity;

import static org.assertj.core.api.Assertions.assertThat;

import de.tum.cit.aet.hephaestus.accounts.identity.IdentityProviderFixtures;
import de.tum.cit.aet.hephaestus.accounts.identity.IdentityProviderRepository;
import de.tum.cit.aet.hephaestus.accounts.identity.spi.IdentityProviderType;
import de.tum.cit.aet.hephaestus.accounts.identity.spi.IntegrationKind;
import de.tum.cit.aet.hephaestus.connections.connection.Connection;
import de.tum.cit.aet.hephaestus.connections.connection.ConnectionFixtures;
import de.tum.cit.aet.hephaestus.connections.connection.ConnectionRepository;
import de.tum.cit.aet.hephaestus.connections.connection.ConnectionState;
import de.tum.cit.aet.hephaestus.connections.inbox.InboxMetricNames;
import de.tum.cit.aet.hephaestus.connections.inbox.OwnInbox;
import de.tum.cit.aet.hephaestus.connections.provider.slack.SlackConfig;
import de.tum.cit.aet.hephaestus.mentor.slack.channel.SlackConsentBlocks;
import de.tum.cit.aet.hephaestus.testconfig.ApiWebTestClient;
import de.tum.cit.aet.hephaestus.testconfig.HeldTransaction;
import de.tum.cit.aet.hephaestus.testconfig.Unique;
import de.tum.cit.aet.hephaestus.testconfig.WorkspaceTestFixtures;
import de.tum.cit.aet.hephaestus.workspaces.AbstractWorkspaceIntegrationTest;
import de.tum.cit.aet.hephaestus.workspaces.WorkspaceRepository;
import io.micrometer.core.instrument.MeterRegistry;
import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.security.GeneralSecurityException;
import java.time.Duration;
import java.time.Instant;
import java.util.HexFormat;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.TimeUnit;
import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;
import org.awaitility.Awaitility;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.parallel.ResourceLock;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.context.ApplicationContext;
import org.springframework.http.HttpStatus;
import org.springframework.http.HttpStatusCode;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.web.reactive.server.WebTestClient;
import org.springframework.transaction.support.TransactionTemplate;
import reactor.core.publisher.Flux;

/**
 * A signed click on a button of Hephaestus in Slack, from the address to the database. The clicks name no channel and
 * no view, so nothing is sent to Slack.
 */
@ResourceLock(OwnInbox.SLACK_WEBHOOKS)
class SlackClickIntegrationTest extends AbstractWorkspaceIntegrationTest {
    private static final String SECRET = "test-slack-signing-secret-not-real";
    private static final String PERSON = "UCLICKING";
    /** Whom the value of the button names. Only who clicks can choose, and only for themselves. */
    private static final String ANOTHER = "UANOTHER";

    private static final String CHOSEN_AT = "1793000010.000100";

    @Autowired
    private WebTestClient http;

    @Autowired
    private ApplicationContext context;

    @Autowired
    private JdbcTemplate jdbc;

    @Autowired
    private TransactionTemplate transactions;

    @Autowired
    private WorkspaceRepository workspaces;

    @Autowired
    private ConnectionRepository connections;

    @Autowired
    private IdentityProviderRepository providers;

    @Autowired
    private MeterRegistry meters;

    private final String team = "T" + Unique.id();
    private long workspaceId;

    @BeforeEach
    void install() {
        workspaceId = Objects.requireNonNull(workspaces
                .saveAndFlush(WorkspaceTestFixtures.activeWorkspace(Unique.name("slack-click")))
                .getId());
        var connection = new Connection(
                workspaceId, IntegrationKind.SLACK, new SlackConfig(team, "UHEPHAESTUS", null, "Slack", null));
        ConnectionFixtures.reachState(connection, ConnectionState.ACTIVE);
        connections.saveAndFlush(connection);
        IdentityProviderFixtures.provider(providers, IdentityProviderType.SLACK, "https://slack.com");
    }

    @Test
    void shouldStoreAWithdrawalBeforeTheAnswerAndNothingAboutThePersonInTheInbox() {
        long otherWorkspaceId = Objects.requireNonNull(workspaces
                .saveAndFlush(WorkspaceTestFixtures.activeWorkspace(Unique.name("slack-click-other")))
                .getId());

        assertThat(send(withdrawal("trigger-stored"))).isEqualTo(HttpStatus.OK);

        // The answer has arrived, and another connection to the database reads what it promises.
        assertThat(withdrawn()).containsExactly(true);
        assertThat(withdrawn(workspaceId, ANOTHER)).isEmpty();
        assertThat(withdrawn(otherWorkspaceId, PERSON))
                .as("the choice counts in the workspace of the Slack team only")
                .isEmpty();
        assertThat(rows()).singleElement().satisfies(row -> {
            assertThat(row).containsEntry("subject", "slack." + team + ".workspace.block_actions");
            assertThat(row).containsEntry("state", "DONE").containsEntry("payload", "{}");
            assertThat(row.values()).noneMatch(value -> String.valueOf(value).contains(PERSON));
        });
    }

    @Test
    void shouldCountARepeatedClickOnceAlsoUnderANewSignature() {
        String withdrawal = withdrawal("trigger-repeated");
        send(withdrawal);
        // The person changes the choice again at the same second, so only the inbox can tell the repetition.
        jdbc.update(
                "UPDATE slack_participant_consent SET ingestion_opted_out = false WHERE workspace_id = ?", workspaceId);

        assertThat(send(withdrawal, Instant.now().minusSeconds(5), SECRET)).isEqualTo(HttpStatus.OK);

        assertThat(withdrawn()).containsExactly(false);
        assertThat(rows()).hasSize(1);
    }

    @Test
    void shouldStoreAWithdrawalWhileTheWorkspaceIsPaused() {
        jdbc.update("UPDATE workspace SET status = 'SUSPENDED' WHERE id = ?", workspaceId);

        assertThat(send(withdrawal("trigger-paused"))).isEqualTo(HttpStatus.OK);

        assertThat(withdrawn()).containsExactly(true);
    }

    @Test
    void shouldConfirmNoWithdrawalThatItCouldNotStoreAndStoreItWhenThePersonPressesAgain() throws Exception {
        String withdrawal = withdrawal("trigger-failed");
        var other = HeldTransaction.holdIn(transactions, jdbc, this::storeAnotherChoice);
        var refused = CompletableFuture.supplyAsync(() -> send(withdrawal), Thread::startVirtualThread);

        other.commitAfter(
                refused,
                () -> assertThat(refused.orTimeout(5, TimeUnit.SECONDS).join())
                        .isEqualTo(HttpStatus.SERVICE_UNAVAILABLE));

        assertThat(withdrawn()).containsExactly(false);
        assertThat(rows()).isEmpty();
        assertThat(send(withdrawal)).isEqualTo(HttpStatus.OK);
        assertThat(withdrawn()).containsExactly(true);
    }

    /** Slack does not repeat a click, so a click outlives the short waits that a message leaves to the next delivery. */
    @Test
    void shouldStoreAWithdrawalAfterAShortWaitForAnotherWriter() throws Exception {
        var other = HeldTransaction.holdIn(transactions, jdbc, this::storeAnotherChoice);
        var answered =
                CompletableFuture.supplyAsync(() -> send(withdrawal("trigger-waiting")), Thread::startVirtualThread);

        // A message would give up after 100 ms.
        other.commitAfter(
                answered,
                () -> Awaitility.await("the click still waits")
                        .pollDelay(Duration.ZERO)
                        .pollInterval(Duration.ofMillis(20))
                        .during(Duration.ofMillis(200))
                        .atMost(Duration.ofSeconds(1))
                        .until(() -> !answered.isDone()));

        assertThat(answered.get(5, TimeUnit.SECONDS)).isEqualTo(HttpStatus.OK);
        assertThat(withdrawn()).containsExactly(true);
    }

    @Test
    void shouldCountAClickWithAWrongSignatureAndStoreNothing() {
        double before = refused();

        assertThat(send(withdrawal("trigger-forged"), Instant.now(), "wrong-secret"))
                .isEqualTo(HttpStatus.UNAUTHORIZED);

        // The server counts for every workspace, and another test can send a wrong signature too.
        assertThat(refused()).isGreaterThanOrEqualTo(before + 1);
        assertThat(withdrawn()).isEmpty();
        assertThat(rows()).isEmpty();
    }

    @Test
    void shouldAcceptAKindOfClickThatHephaestusDoesNotUse() {
        assertThat(send("{\"type\":\"view_closed\",\"team\":{\"id\":\"" + team + "\"}}"))
                .isEqualTo(HttpStatus.OK);

        assertThat(rows()).isEmpty();
    }

    /** The bound on the body refuses it before anything keeps it in memory. */
    @Test
    void shouldRefuseAClickThatDoesNotSayItsLength() {
        http.post()
                .uri(ApiWebTestClient.root(context, "/webhooks/slack/interactivity"))
                .contentType(MediaType.APPLICATION_FORM_URLENCODED)
                .body(Flux.just("payload=", "%7B%7D"), String.class)
                .exchange()
                .expectStatus()
                .isEqualTo(HttpStatus.LENGTH_REQUIRED)
                .expectBody(Void.class);
    }

    private void storeAnotherChoice() {
        jdbc.update(
                "INSERT INTO slack_participant_consent (workspace_id, slack_user_id, ingestion_opted_out, decided_at)"
                        + " VALUES (?, ?, false, '2026-01-01T00:00:00Z')",
                workspaceId,
                PERSON);
    }

    private double refused() {
        return meters.counter(InboxMetricNames.WEBHOOK_REJECTED, "provider", "slack", "reason", "unverified")
                .count();
    }

    private List<@Nullable Boolean> withdrawn() {
        return withdrawn(workspaceId, PERSON);
    }

    private List<@Nullable Boolean> withdrawn(long workspace, String person) {
        return jdbc.queryForList(
                "SELECT ingestion_opted_out FROM slack_participant_consent WHERE workspace_id = ? AND slack_user_id = ?",
                Boolean.class,
                workspace,
                person);
    }

    private List<Map<String, @Nullable Object>> rows() {
        return jdbc.queryForList("""
                SELECT subject, scope_key, delivery_key, state, headers::text AS headers,
                       convert_from(payload, 'UTF8') AS payload
                FROM provider_event WHERE workspace_id = ?
                """, workspaceId);
    }

    private String withdrawal(String trigger) {
        return """
                {"type":"block_actions","trigger_id":"%s","team":{"id":"%s"},"user":{"id":"%s"},
                 "actions":[{"action_id":"%s","action_ts":"%s","value":"%s"}]}
                """.formatted(trigger, team, PERSON, SlackConsentBlocks.ACTION_PARTICIPANT_OPT_OUT, CHOSEN_AT, ANOTHER);
    }

    private HttpStatusCode send(String click) {
        return send(click, Instant.now(), SECRET);
    }

    private HttpStatusCode send(String click, Instant signedAt, String secret) {
        String form = "payload=" + URLEncoder.encode(click, StandardCharsets.UTF_8);
        String timestamp = Long.toString(signedAt.getEpochSecond());
        return http.post()
                .uri(ApiWebTestClient.root(context, "/webhooks/slack/interactivity"))
                .contentType(MediaType.APPLICATION_FORM_URLENCODED)
                .header("X-Slack-Request-Timestamp", timestamp)
                .header("X-Slack-Signature", signature(secret, timestamp, form))
                .bodyValue(form)
                .exchange()
                .expectBody(Void.class)
                .returnResult()
                .getStatus();
    }

    private static String signature(String secret, String timestamp, String form) {
        try {
            var mac = Mac.getInstance("HmacSHA256");
            mac.init(new SecretKeySpec(secret.getBytes(StandardCharsets.UTF_8), "HmacSHA256"));
            byte[] signed = mac.doFinal(("v0:" + timestamp + ":" + form).getBytes(StandardCharsets.UTF_8));
            return "v0=" + HexFormat.of().formatHex(signed);
        } catch (GeneralSecurityException unavailable) {
            throw new IllegalStateException(unavailable);
        }
    }
}

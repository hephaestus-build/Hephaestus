package de.tum.cit.aet.hephaestus.context.integrations.slack.commands.interactivity;

import static org.assertj.core.api.Assertions.assertThat;

import de.tum.cit.aet.hephaestus.accounts.identities.IdentityProvider;
import de.tum.cit.aet.hephaestus.accounts.identities.IdentityProviderRepository;
import de.tum.cit.aet.hephaestus.accounts.identities.spi.IdentityProviderType;
import de.tum.cit.aet.hephaestus.context.connections.connection.ConnectionFixtures;
import de.tum.cit.aet.hephaestus.context.connections.connection.ConnectionRepository;
import de.tum.cit.aet.hephaestus.context.connections.connection.ConnectionState;
import de.tum.cit.aet.hephaestus.context.integrations.slack.access.channel.SlackConsentBlocks;
import de.tum.cit.aet.hephaestus.context.integrations.slack.connections.SlackConfig;
import de.tum.cit.aet.hephaestus.context.sync.inbox.InboxMetricNames;
import de.tum.cit.aet.hephaestus.organizations.workspaces.AbstractWorkspaceIntegrationTest;
import de.tum.cit.aet.hephaestus.organizations.workspaces.WorkspaceRepository;
import de.tum.cit.aet.hephaestus.platform.security.SystemSecrets;
import de.tum.cit.aet.hephaestus.testconfig.ApiWebTestClient;
import de.tum.cit.aet.hephaestus.testconfig.FixtureSql;
import de.tum.cit.aet.hephaestus.testconfig.HeldTransaction;
import de.tum.cit.aet.hephaestus.testconfig.WorkFixtures;
import de.tum.cit.aet.hephaestus.testconfig.WorkspaceTestFixtures;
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
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.context.ApplicationContext;
import org.springframework.http.HttpStatus;
import org.springframework.http.HttpStatusCode;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.web.reactive.server.WebTestClient;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * A signed click on a button of Hephaestus in Slack, from the address to the database. The clicks name no channel and
 * no view, so nothing is sent to Slack.
 */
class SlackClickIntegrationTest extends AbstractWorkspaceIntegrationTest {
    private static final String TEAM = "TCLICK";
    private static final String PERSON = "UCLICKING";
    private static final String CHOSEN_AT = "1793000010.000100";

    @Autowired
    private SystemSecrets signingKeys;

    private static final String signingSecret = "test-signing-key";
    private WorkFixtures.SlackApp app;

    @Autowired
    private WebTestClient http;

    @Autowired
    private ApplicationContext context;

    @Autowired
    @FixtureSql.Rows
    private JdbcTemplate jdbc;

    @Autowired
    @FixtureSql.Rows
    private JdbcTemplate fixtureRows;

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

    private long workspaceId;

    @BeforeEach
    void install() {
        workspaceId = Objects.requireNonNull(workspaces
                .saveAndFlush(WorkspaceTestFixtures.activeWorkspace("slack-click"))
                .getId());
        var connection =
                ConnectionFixtures.slack(workspaceId, new SlackConfig(TEAM, "UHEPHAESTUS", null, "Slack", null));
        app = WorkFixtures.slackApp(workspaceId);
        app.signWith(signingKeys, signingSecret);
        ConnectionFixtures.reachState(connection, ConnectionState.ACTIVE);
        connections.saveAndFlush(connection);
        if (providers
                .findByTypeAndServerUrl(IdentityProviderType.SLACK, "https://slack.com")
                .isEmpty()) {
            providers.saveAndFlush(new IdentityProvider(IdentityProviderType.SLACK, "https://slack.com"));
        }
    }

    @Test
    void shouldStoreAWithdrawalBeforeTheAnswerAndNothingAboutThePersonInTheInbox() {
        assertThat(send(withdrawal("trigger-stored"))).isEqualTo(HttpStatus.OK);

        // The answer has arrived, and another connection to the database reads what it promises.
        assertThat(withdrawn()).containsExactly(true);
        assertThat(rows()).singleElement().satisfies(row -> {
            assertThat(row).containsEntry("subject", "slack.TCLICK.workspace.block_actions");
            assertThat(row).containsEntry("state", "DONE").containsEntry("payload", "{}");
            assertThat(row.values()).noneMatch(value -> String.valueOf(value).contains(PERSON));
        });
    }

    @Test
    void shouldCountARepeatedClickOnceAlsoUnderANewSignature() {
        String withdrawal = withdrawal("trigger-repeated");
        send(withdrawal);
        // The person changes the choice again at the same second, so only the inbox can tell the repetition.
        fixtureRows.update(
                "UPDATE slack.participant_consent SET ingestion_opted_out = false WHERE workspace_id = ?", workspaceId);

        assertThat(send(withdrawal, Instant.now().minusSeconds(5), signingSecret))
                .isEqualTo(HttpStatus.OK);

        assertThat(withdrawn()).containsExactly(false);
        assertThat(rows()).hasSize(1);
    }

    @Test
    void shouldStoreAWithdrawalWhileTheWorkspaceIsPaused() {
        fixtureRows.update("UPDATE workspace SET status = 'SUSPENDED' WHERE id = ?", workspaceId);

        assertThat(send(withdrawal("trigger-paused"))).isEqualTo(HttpStatus.OK);

        assertThat(withdrawn()).containsExactly(true);
    }

    @Test
    void shouldConfirmNoWithdrawalThatItCouldNotStoreAndStoreItWhenThePersonPressesAgain() throws Exception {
        String withdrawal = withdrawal("trigger-failed");
        var other = HeldTransaction.holdIn(transactions, jdbc, this::storeAnotherChoice);
        var refused = CompletableFuture.supplyAsync(() -> send(withdrawal));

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
        var answered = CompletableFuture.supplyAsync(() -> send(withdrawal("trigger-waiting")));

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

        assertThat(refused()).isEqualTo(before + 1);
        assertThat(withdrawn()).isEmpty();
        assertThat(rows()).isEmpty();
    }

    @Test
    void shouldAcceptAKindOfClickThatHephaestusDoesNotUse() {
        assertThat(send("{\"type\":\"view_closed\",\"team\":{\"id\":\"" + TEAM + "\"}}"))
                .isEqualTo(HttpStatus.OK);

        assertThat(rows()).isEmpty();
    }

    private void storeAnotherChoice() {
        fixtureRows.update(
                "INSERT INTO slack.participant_consent (workspace_id, slack_team_id, slack_user_id,"
                        + " ingestion_opted_out, decided_at) VALUES (?, ?, ?, false, '2026-01-01T00:00:00Z')",
                workspaceId,
                TEAM,
                PERSON);
    }

    private double refused() {
        return meters.counter(InboxMetricNames.WEBHOOK_REJECTED, "provider", "slack", "reason", "unverified")
                .count();
    }

    private List<@Nullable Boolean> withdrawn() {
        return fixtureRows.queryForList(
                "SELECT ingestion_opted_out FROM slack.participant_consent WHERE workspace_id = ? AND slack_user_id ="
                        + " ?",
                Boolean.class,
                workspaceId,
                PERSON);
    }

    private List<Map<String, @Nullable Object>> rows() {
        return fixtureRows.queryForList("""
            SELECT subject, scope_key, delivery_key, state, source_server_url, about::text AS resources, sender::text AS sender,
                   convert_from(payload, 'UTF8') AS payload
            FROM provider_event WHERE workspace_id = ?
            """, workspaceId);
    }

    private static String withdrawal(String trigger) {
        return """
            {"type":"block_actions","trigger_id":"%s","team":{"id":"%s"},"user":{"id":"%s"},
             "actions":[{"action_id":"%s","action_ts":"%s"}]}
            """.formatted(trigger, TEAM, PERSON, SlackConsentBlocks.ACTION_PARTICIPANT_OPT_OUT, CHOSEN_AT);
    }

    private HttpStatusCode send(String click) {
        return send(click, Instant.now(), signingSecret);
    }

    private HttpStatusCode send(String click, Instant signedAt, String secret) {
        String form = "payload="
                + URLEncoder.encode(
                        "{\"api_app_id\":\"" + app.nativeId() + "\","
                                + click.stripLeading().substring(1),
                        StandardCharsets.UTF_8);
        String timestamp = Long.toString(signedAt.getEpochSecond());
        return http.post()
                .uri(ApiWebTestClient.root(context, app.path() + "/interactivity"))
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

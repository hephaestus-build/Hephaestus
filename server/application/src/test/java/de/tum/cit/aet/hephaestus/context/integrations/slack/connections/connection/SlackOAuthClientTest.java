package de.tum.cit.aet.hephaestus.context.integrations.slack.connections.connection;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.junit.jupiter.api.Assertions.assertNotNull;

import de.tum.cit.aet.hephaestus.accounts.identities.apps.WorkspaceApps.Registration;
import de.tum.cit.aet.hephaestus.context.connections.integrations.CredentialBundle.BearerToken;
import de.tum.cit.aet.hephaestus.context.connections.integrations.ProviderReply.ThrottleException;
import de.tum.cit.aet.hephaestus.context.integrations.slack.connections.client.LocalSlack;
import de.tum.cit.aet.hephaestus.context.integrations.slack.connections.client.SlackClient;
import de.tum.cit.aet.hephaestus.context.integrations.slack.connections.connection.SlackOAuthClient.OAuthV2Access;
import de.tum.cit.aet.hephaestus.context.integrations.slack.connections.credential.SlackTokenAnswer;
import de.tum.cit.aet.hephaestus.platform.web.errors.TransientFailures;
import de.tum.cit.aet.hephaestus.testconfig.BaseUnitTest;
import java.io.IOException;
import java.util.UUID;
import mockwebserver3.MockResponse;
import mockwebserver3.MockWebServer;
import mockwebserver3.RecordedRequest;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

class SlackOAuthClientTest extends BaseUnitTest {

    private MockWebServer slackMock;
    private SlackClient slack;
    private SlackOAuthClient client;
    private static final Registration APP =
            new Registration(UUID.randomUUID(), "test-client-id", "test-client-secret", "read", "A1");

    @BeforeEach
    void setUp() throws IOException {
        slackMock = new MockWebServer();
        slackMock.start();
        slack = LocalSlack.client(slackMock);
        client = new SlackOAuthClient(slack);
    }

    @AfterEach
    void tearDown() throws IOException {
        slack.close();
        slackMock.close();
    }

    @Test
    void exchangeCode_happyPath_returnsBoundAccessRecord() throws Exception {
        slackMock.enqueue(new MockResponse.Builder()
                .code(200)
                .addHeader("Content-Type", "application/json")
                .body("{\"ok\":true,\"access_token\":\"xoxb-abc\",\"app_id\":\"A1\",\"bot_user_id\":\"U1\","
                        + "\"team\":{\"id\":\"T1\",\"name\":\"Acme\"},"
                        + "\"scope\":\"chat:write,users:read\"}")
                .build());

        OAuthV2Access r = client.exchangeCode(APP, "code-123", "https://example.test/cb");

        assertThat(r.ok()).isTrue();
        assertThat(r.accessToken()).isEqualTo("xoxb-abc");
        assertThat(required(r.team()).id()).isEqualTo("T1");
        assertThat(r.appId()).isEqualTo("A1");

        RecordedRequest req = slackMock.takeRequest();
        assertThat(required(req.getBody()).utf8())
                .contains("client_id=test-client-id", "redirect_uri=https%3A%2F%2Fexample.test%2Fcb");
    }

    @Test
    void exchangeCode_slackOkFalse_throwsWithSlackErrorCode() {
        slackMock.enqueue(new MockResponse.Builder()
                .code(200)
                .addHeader("Content-Type", "application/json")
                .body("{\"ok\":false,\"error\":\"invalid_code\"}")
                .build());

        assertThatThrownBy(() -> client.exchangeCode(APP, "bad", "https://example.test/api/oauth/callback/slack"))
                .isInstanceOf(SlackOAuthException.class)
                .hasMessageContaining("invalid_code");
    }

    @Test
    void exchangeCode_returnsRotationFields_passesThroughForStrategyToReject() {
        slackMock.enqueue(new MockResponse.Builder()
                .code(200)
                .addHeader("Content-Type", "application/json")
                .body("{\"ok\":true,\"access_token\":\"xoxe-abc\",\"team\":{\"id\":\"T1\",\"name\":\"Acme\"},"
                        + "\"expires_in\":43200,\"refresh_token\":\"xoxe-1-refresh\"}")
                .build());

        OAuthV2Access r = client.exchangeCode(APP, "code", "https://example.test/api/oauth/callback/slack");

        // The client surfaces rotation fields. The strategy decides whether to reject —
        // see SlackConnectionStrategyTest.finalize_rejectsRotationFields.
        assertThat(r.ok()).isTrue();
        assertThat(r.expiresIn()).isEqualTo(43200);
        assertThat(r.refreshToken()).isEqualTo("xoxe-1-refresh");
    }

    @Test
    void exchangeCode_blankClientCredentials_throwsBeforeHttp() throws IOException {
        var unconfigured = new Registration(UUID.randomUUID(), "", "", "read", "A1");
        assertThatThrownBy(() ->
                        client.exchangeCode(unconfigured, "code", "https://example.test/api/oauth/callback/slack"))
                .isInstanceOf(SlackOAuthException.class)
                .hasMessageContaining("slack oauth client not configured");
        assertThat(slackMock.getRequestCount()).isEqualTo(0);
    }

    @Test
    void revokeStrict_doesNotTreatAnAlreadyRevokedTokenAsThisAttemptsTerminalReceipt() {
        slackMock.enqueue(new MockResponse.Builder()
                .code(200)
                .addHeader("Content-Type", "application/json")
                .body("{\"ok\":false,\"error\":\"token_revoked\"}")
                .build());

        assertThatThrownBy(() -> client.revokeStrict("T1", "xoxb-revoked"))
                .isInstanceOf(SlackOAuthException.class)
                .hasMessage("token_revoked");
    }

    @Test
    void shouldRequirePositiveRevocationInTheSlackReceipt() {
        slackMock.enqueue(new MockResponse.Builder()
                .code(200)
                .addHeader("Content-Type", "application/json")
                .body("{\"ok\":true,\"revoked\":true}")
                .build());
        assertThatCode(() -> client.revokeStrict("T1", "xoxb-spent")).doesNotThrowAnyException();
    }

    @ParameterizedTest
    @ValueSource(strings = {"{\"ok\":true,\"revoked\":false}", "{\"ok\":true}"})
    void shouldRetainUncertaintyWhenSlackDidNotRevokeTheToken(String body) {
        slackMock.enqueue(new MockResponse.Builder()
                .code(200)
                .addHeader("Content-Type", "application/json")
                .body(body)
                .build());
        assertThatThrownBy(() -> client.revokeStrict("T1", "xoxb-live"))
                .isInstanceOf(SlackOAuthException.class)
                .hasMessage("revocation_unconfirmed");
    }

    @Test
    void shouldExposeARevokedIdentityAsAbsenceWithoutADeleteReceipt() {
        slackMock.enqueue(new MockResponse.Builder()
                .code(200)
                .addHeader("Content-Type", "application/json")
                .body("{\"ok\":false,\"error\":\"token_revoked\"}")
                .build());
        assertThatThrownBy(() -> client.botIdentity("xoxb-revoked"))
                .isInstanceOf(SlackOAuthException.class)
                .hasMessage("token_revoked");
    }

    @Test
    void revokeStrict_propagatesProviderFailure() {
        slackMock.enqueue(new MockResponse.Builder()
                .code(200)
                .addHeader("Content-Type", "application/json")
                .body("{\"ok\":false,\"error\":\"invalid_auth\"}")
                .build());

        assertThatThrownBy(() -> client.revokeStrict("T1", "xoxb-invalid"))
                .isInstanceOf(SlackOAuthException.class)
                .hasMessageContaining("invalid_auth");
    }

    @Test
    void shouldReadTheGrantedScopesFromTheHeaderOfAuthTest() throws Exception {
        slackMock.enqueue(new MockResponse.Builder()
                .code(200)
                .addHeader("Content-Type", "application/json")
                .addHeader("X-OAuth-Scopes", "chat:write,assistant:write, im:history")
                .body("{\"ok\":true,\"team_id\":\"T1\",\"user_id\":\"U1\"}")
                .build());

        assertThat(client.grantedScopes("T1", "xoxb-abc"))
                .containsExactlyInAnyOrder("chat:write", "assistant:write", "im:history");

        RecordedRequest req = slackMock.takeRequest();
        assertThat(req.getUrl().encodedPath()).isEqualTo("/api/auth.test");
        assertThat(req.getHeaders().get("Authorization")).isEqualTo("Bearer xoxb-abc");
    }

    @Test
    void shouldRejectTheScopesOfAnotherTeam() {
        slackMock.enqueue(new MockResponse.Builder()
                .code(200)
                .addHeader("Content-Type", "application/json")
                .addHeader("X-OAuth-Scopes", "chat:write")
                .body("{\"ok\":true,\"team_id\":\"T2\",\"user_id\":\"U1\"}")
                .build());

        assertThatThrownBy(() -> client.grantedScopes("T1", "xoxb-other"))
                .isInstanceOf(SlackOAuthException.class)
                .hasMessage("token_of_another_team");
        assertThat(slackMock.getRequestCount()).isOne();
    }

    @Test
    void shouldRefuseToNameTheGrantedScopesWhenSlackSendsNoScopeHeader() {
        slackMock.enqueue(new MockResponse.Builder()
                .code(200)
                .addHeader("Content-Type", "application/json")
                .body("{\"ok\":true,\"team_id\":\"T1\",\"user_id\":\"U1\"}")
                .build());

        assertThatThrownBy(() -> client.grantedScopes("T1", "xoxb-abc"))
                .isInstanceOf(SlackOAuthException.class)
                .hasMessage("scopes_not_reported");
    }

    @Test
    void shouldRefuseToNameTheGrantedScopesWhenSlackRefusesTheToken() {
        slackMock.enqueue(new MockResponse.Builder()
                .code(200)
                .addHeader("Content-Type", "application/json")
                .addHeader("X-OAuth-Scopes", "")
                .body("{\"ok\":false,\"error\":\"invalid_auth\"}")
                .build());

        assertThatThrownBy(() -> client.grantedScopes("T1", "xoxb-invalid"))
                .isInstanceOf(SlackOAuthException.class)
                .hasMessage("invalid_auth");
    }

    @ParameterizedTest
    @ValueSource(strings = {"token_revoked", "account_inactive"})
    void shouldSayThatATokenEndedWhenSlackSaysSo(String error) {
        answer("{\"ok\":false,\"error\":\"" + error + "\"}");

        assertThat(client.check("T1", new BearerToken("xoxb-old", null)).answer())
                .isEqualTo(SlackTokenAnswer.ENDED);
    }

    /** Slack gives the same answer for an app that is still installed, when it does not allow the address of the server. */
    @Test
    void shouldNotSayThatATokenEndedWhenSlackOnlyRefusesIt() {
        answer("{\"ok\":false,\"error\":\"invalid_auth\"}");

        assertThat(client.check("T1", new BearerToken("xoxb-refused", null)).answer())
                .isEqualTo(SlackTokenAnswer.REFUSED);
    }

    /** Neither error is about the token itself, and Slack says that it can add errors. No later try changes the answer. */
    @ParameterizedTest
    @ValueSource(strings = {"org_login_required", "ekm_access_denied", "an_error_that_slack_adds_later"})
    void shouldSayThatSlackDoesNotAcceptATokenWhenItsAnswerIsUnknown(String error) {
        answer("{\"ok\":false,\"error\":\"" + error + "\"}");

        assertThat(client.check("T1", new BearerToken("xoxb-unknown", null)))
                .isEqualTo(new SlackOAuthClient.TokenCheck(SlackTokenAnswer.REFUSED, error));
    }

    @Test
    void shouldAcceptATokenThatSlackAcceptsForTheTeam() {
        answer("{\"ok\":true,\"team_id\":\"T1\",\"user_id\":\"U1\"}");

        assertThat(client.check("T1", new BearerToken("xoxb-new", null)).answer())
                .isEqualTo(SlackTokenAnswer.ACCEPTED);
    }

    @ParameterizedTest
    @ValueSource(
            strings = {
                "{\"ok\":false,\"error\":\"service_unavailable\"}",
                "{\"ok\":false,\"error\":\"internal_error\"}",
                "{\"ok\":false,\"error\":\"ratelimited\"}",
                "{\"ok\":false,\"error\":\"rate_limited\"}",
                "{\"ok\":false,\"error\":\"team_added_to_org\"}",
                "{\"ok\":false}",
                "{\"ok\":true}",
                "{\"ok\":true,\"team_id\":\"T2\",\"user_id\":\"U1\"}"
            })
    void shouldDecideNothingAboutATokenWhenSlackGivesNoClearAnswer(String body) {
        answer(body);

        assertThatThrownBy(() -> client.check("T1", new BearerToken("xoxb-unclear", null)))
                .isInstanceOf(SlackOAuthException.class);
    }

    @Test
    void shouldReportAnOutageDuringATokenCheckAsTransient() {
        for (int attempt = 0; attempt < 3; attempt++)
            slackMock.enqueue(new MockResponse.Builder().code(503).build());

        assertThatThrownBy(() -> client.check("T1", new BearerToken("xoxb-outage", null)))
                .isInstanceOfSatisfying(SlackOAuthException.class, failure -> {
                    assertThat(failure.error()).isEqualTo("transport_failure");
                    assertThat(TransientFailures.isTransient(failure)).isTrue();
                });
    }

    /** A check that asks again before that time would only make the limit last longer. */
    @Test
    void shouldNameTheEndOfALimitThatSlackPutOnATokenCheck() {
        slackMock.enqueue(new MockResponse.Builder()
                .code(429)
                .addHeader("Retry-After", "60")
                .build());

        for (int attempt = 0; attempt < 2; attempt++)
            assertThatThrownBy(() -> client.check("T1", new BearerToken("xoxb-limited", null)))
                    .hasMessage("ratelimited")
                    .hasCauseInstanceOf(ThrottleException.class);

        assertThat(slackMock.getRequestCount()).isOne();
    }

    /** The connections of other Slack workspaces must not wait for this one. */
    @Test
    void shouldHoldBackOnlyTheRevocationOfTheTeamThatSlackLimited() {
        slackMock.enqueue(new MockResponse.Builder()
                .code(429)
                .addHeader("Retry-After", "60")
                .build());
        answer("{\"ok\":true,\"revoked\":true}");

        for (int attempt = 0; attempt < 2; attempt++)
            assertThatThrownBy(() -> client.revokeStrict("T1", "xoxb-limited"))
                    .hasMessage("ratelimited")
                    .hasCauseInstanceOf(ThrottleException.class);
        assertThatCode(() -> client.revokeStrict("T2", "xoxb-other")).doesNotThrowAnyException();

        assertThat(slackMock.getRequestCount()).isEqualTo(2);
    }

    @Test
    void shouldHoldBackOnlyTheScopeReadOfTheTeamThatSlackLimited() {
        slackMock.enqueue(new MockResponse.Builder()
                .code(429)
                .addHeader("Retry-After", "60")
                .build());
        slackMock.enqueue(new MockResponse.Builder()
                .code(200)
                .addHeader("Content-Type", "application/json")
                .addHeader("X-OAuth-Scopes", "chat:write")
                .body("{\"ok\":true,\"team_id\":\"T2\",\"user_id\":\"U1\"}")
                .build());

        for (int attempt = 0; attempt < 2; attempt++)
            assertThatThrownBy(() -> client.grantedScopes("T1", "xoxb-limited")).hasMessage("ratelimited");
        assertThat(client.grantedScopes("T2", "xoxb-other")).containsExactly("chat:write");

        assertThat(slackMock.getRequestCount()).isEqualTo(2);
    }

    @Test
    void shouldExchangeACodeOnceWhenSlackHasAnOutage() {
        slackMock.enqueue(new MockResponse.Builder().code(503).build());

        assertThatThrownBy(() -> client.exchangeCode(APP, "code", "https://example.test/api/oauth/callback/slack"))
                .isInstanceOf(SlackOAuthException.class)
                .hasMessage("transport_failure");

        assertThat(slackMock.getRequestCount()).isOne();
    }

    private void answer(String body) {
        slackMock.enqueue(new MockResponse.Builder()
                .code(200)
                .addHeader("Content-Type", "application/json")
                .body(body)
                .build());
    }

    private static <T> T required(@Nullable T value) {
        assertNotNull(value);
        return value;
    }
}

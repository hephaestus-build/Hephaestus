package de.tum.cit.aet.hephaestus.integration.slack.messaging;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import com.slack.api.SlackConfig;
import de.tum.cit.aet.hephaestus.connections.integration.core.connection.CredentialUnreadableException;
import de.tum.cit.aet.hephaestus.connections.integration.core.spi.ApiCredentialProvider.BearerToken;
import de.tum.cit.aet.hephaestus.core.privacy.spi.SlackReplyDeletion;
import de.tum.cit.aet.hephaestus.core.privacy.spi.SlackReplyDeletion.Outcome;
import de.tum.cit.aet.hephaestus.core.security.MissingCredentialKeyException;
import de.tum.cit.aet.hephaestus.integration.core.egress.OutboundEgressGuard;
import de.tum.cit.aet.hephaestus.integration.core.spi.IntegrationKind;
import de.tum.cit.aet.hephaestus.integration.slack.credentials.SlackCredentialProvider;
import de.tum.cit.aet.hephaestus.integration.slack.metrics.SlackMetrics;
import de.tum.cit.aet.hephaestus.testconfig.BaseUnitTest;
import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import java.io.IOException;
import java.time.Duration;
import java.util.Objects;
import java.util.Optional;
import mockwebserver3.MockResponse;
import mockwebserver3.MockWebServer;
import mockwebserver3.SocketEffect;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.mockito.Mock;

class SlackReplyDeletionAdapterTest extends BaseUnitTest {
    private static final String LOCATOR = "slack:T1/D1/110.000001?question=7c9e6679-7425-40de-944b-e07fc1f90ae7";

    @Mock
    private SlackCredentialProvider credentials;

    private MockWebServer slackApi;
    private SlackMessageService messages;
    private SlackRateLimitTracker rateLimits;
    private boolean silent;
    private boolean barrierUp;

    @BeforeEach
    void setUp() throws IOException {
        silent = false;
        barrierUp = false;
        slackApi = new MockWebServer();
        slackApi.start();
        SlackConfig config = new SlackConfig();
        config.setHttpClientCallTimeoutMillis(1000);
        config.setMethodsEndpointUrlPrefix(slackApi.url("/api/").toString());
        config.getMethodsConfig().setStatsEnabled(false);
        rateLimits = new SlackRateLimitTracker(new SimpleMeterRegistry());
        messages = new SlackMessageService(
                SlackSendFence.client(config),
                credentials,
                rateLimits,
                new OutboundEgressGuard(() -> silent, () -> barrierUp),
                new SlackMetrics(new SimpleMeterRegistry()),
                new VirtualSlackTime());
    }

    @AfterEach
    void tearDown() {
        messages.close();
        slackApi.close();
    }

    @Test
    void shouldDeleteOnlyTheNamedMessageWithTheTeamsConnection() throws InterruptedException {
        connected();
        slackApi.enqueue(answer("{\"ok\":true,\"channel\":\"D1\",\"ts\":\"110.000001\"}"));

        assertThat(delete(LOCATOR)).isEqualTo(new Outcome.Deleted());

        var request = slackApi.takeRequest();
        assertThat(request.getUrl().encodedPath()).isEqualTo("/api/chat.delete");
        assertThat(request.getHeaders().get("Authorization")).isEqualTo("Bearer xoxb-t1");
        assertThat(Objects.requireNonNull(request.getBody()).utf8()).contains("channel=D1", "ts=110.000001");
        assertThat(slackApi.getRequestCount()).isOne();
    }

    @Test
    void shouldReportAMessageThatSlackNoLongerHoldsAsGone() {
        connected();
        slackApi.enqueue(refusal("message_not_found"));

        assertThat(delete(LOCATOR)).isEqualTo(new Outcome.AlreadyGone());
    }

    /** The send recorded no DM, so the message can be in an earlier one (#5842). */
    @Test
    void shouldNotCountAMissingMessageAsGoneWhenItsDmWasNotRecorded() {
        connected();
        slackApi.enqueue(refusal("message_not_found"));

        assertThat(delete(LOCATOR + SlackReplyDeletion.DM_UNRECORDED))
                .isEqualTo(new Outcome.NotDeletable("message_not_found"));
    }

    /** The app may only have lost sight of a private channel, so its message is not proved gone (#5447 C1). */
    @Test
    void shouldNotCountAMessageInAChannelThatSlackNoLongerShowsAsGone() {
        connected();
        slackApi.enqueue(refusal("channel_not_found"));

        assertThat(delete(LOCATOR)).isEqualTo(new Outcome.NotDeletable("channel_not_found"));
    }

    @ParameterizedTest
    @ValueSource(
            strings = {
                "cant_delete_message",
                "not_in_channel",
                "invalid_auth",
                "token_revoked",
                "account_inactive",
                "missing_scope",
                "compliance_exports_prevent_deletion"
            })
    void shouldReportSlacksRefusalOnceWithItsCode(String code) {
        connected();
        slackApi.enqueue(refusal(code));

        assertThat(delete(LOCATOR)).isEqualTo(new Outcome.NotDeletable(code));
        assertThat(slackApi.getRequestCount()).isOne();
    }

    @ParameterizedTest
    @ValueSource(strings = {"internal_error", "fatal_error", "service_unavailable", "request_timeout", "ratelimited"})
    void shouldLeaveASlackFailureToALaterCall(String code) {
        connected();
        slackApi.enqueue(refusal(code));

        assertThat(delete(LOCATOR)).isEqualTo(new Outcome.Transient(code, null));
        assertThat(slackApi.getRequestCount()).isOne();
    }

    @Test
    void shouldReturnSlacksWaitOnARateLimitWithoutASecondCallOrAPostThrottle() {
        connected();
        slackApi.enqueue(new MockResponse.Builder()
                .code(429)
                .addHeader("Retry-After", "7")
                .addHeader("Content-Type", "application/json")
                .body("{\"ok\":false,\"error\":\"ratelimited\"}")
                .build());

        assertThat(delete(LOCATOR)).isEqualTo(new Outcome.Transient("ratelimited", Duration.ofSeconds(7)));
        assertThat(slackApi.getRequestCount()).isOne();
        assertThat(rateLimits.remainingPostThrottle(7L)).isEqualTo(Duration.ZERO);
    }

    @Test
    void shouldDeleteWhileSlackThrottlesPosts() {
        connected();
        rateLimits.recordPostThrottle(7L, 60_000);
        slackApi.enqueue(answer("{\"ok\":true}"));

        assertThat(delete(LOCATOR)).isEqualTo(new Outcome.Deleted());
    }

    @Test
    void shouldLeaveAServerErrorToALaterCall() {
        connected();
        slackApi.enqueue(new MockResponse.Builder().code(503).build());

        assertThat(delete(LOCATOR)).isEqualTo(new Outcome.Transient("transport_failure", null));
        assertThat(slackApi.getRequestCount()).isOne();
    }

    @Test
    void shouldLeaveALostResponseToALaterCall() {
        connected();
        slackApi.enqueue(new MockResponse.Builder()
                .onResponseStart(SocketEffect.ShutdownConnection.INSTANCE)
                .build());

        assertThat(delete(LOCATOR)).isEqualTo(new Outcome.Transient("transport_failure", null));
    }

    @Test
    void shouldSendNothingInSilentMode() {
        silent = true;

        assertThat(delete(LOCATOR)).isEqualTo(new Outcome.Transient("silent_mode_engaged", null));
        assertThat(slackApi.getRequestCount()).isZero();
        verifyNoInteractions(credentials);
    }

    @Test
    void shouldLeaveADeletionToALaterCallWhileTheRestoreBarrierIsUp() {
        barrierUp = true;

        assertThat(delete(LOCATOR)).isEqualTo(new Outcome.Transient("silent_mode_engaged", null));
        assertThat(slackApi.getRequestCount()).isZero();
        verifyNoInteractions(credentials);
    }

    @Test
    void shouldSendNothingWhenTheWriteIsNotAdmitted() {
        connected();

        var adapter = new SlackReplyDeletionAdapter(messages);

        assertThat(adapter.delete(7L, LOCATOR, () -> false)).isEqualTo(new Outcome.Transient("not_admitted", null));
        assertThat(slackApi.getRequestCount()).isZero();
    }

    @Test
    void shouldReportAWorkspaceWithoutAConnectionForTheTeam() {
        when(credentials.resolveActiveTeam(eq(7L), eq("T1"), any())).thenReturn(Optional.empty());

        assertThat(delete(LOCATOR)).isEqualTo(new Outcome.NotDeletable("no_active_slack_connection"));
        assertThat(slackApi.getRequestCount()).isZero();
    }

    @Test
    void shouldReportAConnectionWhoseTokenCannotBeRead() {
        when(credentials.resolveActiveTeam(eq(7L), eq("T1"), any()))
                .thenThrow(new CredentialUnreadableException(
                        1L, IntegrationKind.SLACK, new IllegalStateException("tampered")));

        assertThat(delete(LOCATOR)).isEqualTo(new Outcome.NotDeletable("credential_unreadable"));
        assertThat(slackApi.getRequestCount()).isZero();
    }

    @Test
    void shouldLeaveTheDeleteToALaterCallWhileTheCredentialKeyIsMissing() {
        when(credentials.resolveActiveTeam(eq(7L), eq("T1"), any()))
                .thenThrow(new MissingCredentialKeyException("no key for this credential"));

        assertThat(delete(LOCATOR)).isEqualTo(new Outcome.Transient("credential_key_missing", null));
        assertThat(slackApi.getRequestCount()).isZero();
    }

    @ParameterizedTest
    @ValueSource(
            strings = {
                "slack:T1/D1?after=100.000001&question=7c9e6679-7425-40de-944b-e07fc1f90ae7",
                "slack:conversation/7c9e6679-7425-40de-944b-e07fc1f90ae7",
                "slack:null/D1/110.000001?question=7c9e6679-7425-40de-944b-e07fc1f90ae7",
                "slack:T1/D1/110.000001",
                "slack:T1/D1/110.000001/110.000002?question=7c9e6679-7425-40de-944b-e07fc1f90ae7",
                "https://github.com/acme/app/pull/7#issuecomment-1",
                ""
            })
    void shouldRefuseALocatorThatNamesNoMessageWithoutCallingSlack(String locator) {
        assertThat(delete(locator)).isEqualTo(new Outcome.NotDeletable("invalid_locator"));
        assertThat(slackApi.getRequestCount()).isZero();
        verifyNoInteractions(credentials);
    }

    private Outcome delete(String locator) {
        return new SlackReplyDeletionAdapter(messages).delete(7L, locator, () -> true);
    }

    private void connected() {
        when(credentials.resolveActiveTeam(eq(7L), eq("T1"), any()))
                .thenReturn(Optional.of(new BearerToken("xoxb-t1", null)));
    }

    private static MockResponse answer(String body) {
        return new MockResponse.Builder()
                .addHeader("Content-Type", "application/json")
                .body(body)
                .build();
    }

    private static MockResponse refusal(String code) {
        return answer("{\"ok\":false,\"error\":\"" + code + "\"}");
    }
}

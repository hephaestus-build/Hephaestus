package de.tum.cit.aet.hephaestus.context.integrations.slack.connections.connection;

import static de.tum.cit.aet.hephaestus.testconfig.InstanceWebhooksFixture.changesWhen;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import de.tum.cit.aet.hephaestus.accounts.identities.apps.WorkspaceApps.Registration;
import de.tum.cit.aet.hephaestus.accounts.identities.apps.WorkspaceApps;
import de.tum.cit.aet.hephaestus.accounts.identities.spi.IntegrationKind;
import de.tum.cit.aet.hephaestus.accounts.sessions.auth.AuthPropertiesFixture;
import de.tum.cit.aet.hephaestus.context.connections.connection.oauth.OAuthStates;
import de.tum.cit.aet.hephaestus.context.connections.integrations.ConnectFailure;
import de.tum.cit.aet.hephaestus.context.connections.integrations.ConnectionStrategy.ConnectFinalization;
import de.tum.cit.aet.hephaestus.context.connections.integrations.ConnectionStrategy.InitiateRequest;
import de.tum.cit.aet.hephaestus.context.connections.integrations.ConnectionTarget;
import de.tum.cit.aet.hephaestus.context.connections.integrations.CredentialBundle.BearerToken;
import de.tum.cit.aet.hephaestus.context.connections.integrations.SignedState;
import de.tum.cit.aet.hephaestus.context.integrations.slack.connections.SlackConfig;
import de.tum.cit.aet.hephaestus.context.integrations.slack.connections.connection.SlackOAuthClient.OAuthV2Access;
import de.tum.cit.aet.hephaestus.platform.security.PublicApiUrls;
import de.tum.cit.aet.hephaestus.platform.web.errors.InvalidInputException;
import de.tum.cit.aet.hephaestus.platform.web.errors.PublicAddressNotConfirmedException;
import de.tum.cit.aet.hephaestus.testconfig.BaseUnitTest;
import java.net.URI;
import java.net.URLDecoder;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.mockito.Mock;
import org.mockito.Mockito;
import org.springframework.web.util.UriComponentsBuilder;

@Tag("unit")
class SlackConnectionStrategyTest extends BaseUnitTest {

    private static final Instant STATE_EXPIRY = Instant.parse("2026-12-01T09:10:00Z");

    @Mock
    private OAuthStates oauthStates;

    @Mock
    private SlackOAuthClient oauthClient;

    private SlackConnectionStrategy strategy;
    private static final Registration APP = new Registration(UUID.randomUUID(), "client-id", "test", "read", "A1");
    private final WorkspaceApps apps = new WorkspaceApps() {
        @Override
        public boolean available(long workspaceId, UUID appId) {
            return find(workspaceId, IntegrationKind.SLACK, appId).isPresent();
        }

        @Override
        public Optional<Long> server(long workspace, IntegrationKind kind, UUID appId, String origin) {
            return find(workspace, kind, appId)
                    .filter(app -> origin.equals("https://slack.com"))
                    .map(app -> 1L);
        }

        @Override
        public Optional<Registration> select(long workspace, IntegrationKind kind) {
            return find(workspace, kind, APP.appId());
        }

        @Override
        public Optional<Registration> find(long workspace, IntegrationKind kind, UUID id) {
            return workspace == 42 && kind.equals(IntegrationKind.SLACK) && id.equals(APP.appId())
                    ? Optional.of(APP)
                    : Optional.empty();
        }
    };

    @BeforeEach
    void setUp() {
        strategy = new SlackConnectionStrategy(
                oauthStates,
                oauthClient,
                changesWhen(() -> true),
                apps,
                new PublicApiUrls(AuthPropertiesFixture.withIssuer(URI.create("https://app.test"))));
    }

    private static ConnectionTarget target() {
        return new ConnectionTarget(IntegrationKind.SLACK, 42L, null, APP.appId());
    }

    @Test
    void shouldSendNoCodeToSlackUntilTheServerMayChangeSomethingAtAProvider() {
        var held = new SlackConnectionStrategy(
                oauthStates,
                oauthClient,
                changesWhen(() -> false),
                apps,
                new PublicApiUrls(AuthPropertiesFixture.withIssuer(URI.create("https://app.test"))));

        assertThatThrownBy(() -> held.finalizeConnect(target(), Map.of("code", "c1")))
                .isInstanceOf(PublicAddressNotConfirmedException.class);

        verifyNoInteractions(oauthClient);
    }

    @ParameterizedTest
    @ValueSource(strings = {"invalid_code", "access_denied", "bad_client_secret"})
    void shouldAnswerARefusalOfSlackWithItsOwnSentence(String reason) {
        when(oauthClient.exchangeCode(eq(APP), eq("c1"), any())).thenThrow(new SlackOAuthException(reason));

        ConnectFinalization r = strategy.finalizeConnect(target(), Map.of("code", "c1"));

        assertThat(r).isInstanceOf(ConnectFinalization.Failed.class);
        assertThat(((ConnectFinalization.Failed) r).failure()).isEqualTo(ConnectFailure.APP_REFUSED);
        assertThat(((ConnectFinalization.Failed) r).reason())
                .startsWith("Slack refused the connection.")
                .doesNotContain(reason);
    }

    @ParameterizedTest
    @ValueSource(strings = {"transport_failure", "internal_error", "fatal_error"})
    void shouldNotCallAFaultOfSlackARefusal(String reason) {
        when(oauthClient.exchangeCode(eq(APP), eq("c1"), any())).thenThrow(new SlackOAuthException(reason));

        assertThatThrownBy(() -> strategy.finalizeConnect(target(), Map.of("code", "c1")))
                .isInstanceOf(SlackOAuthException.class);
    }

    @Test
    void finalize_rotationFields_rejectsWithExplicitMessage() {
        when(oauthClient.exchangeCode(eq(APP), eq("c"), any()))
                .thenReturn(new OAuthV2Access(
                        true,
                        null,
                        "xoxe-abc",
                        new OAuthV2Access.Team("T1", "Acme"),
                        /* expiresIn */ 43200,
                        /* refreshToken */ "xoxe-refresh"));

        ConnectFinalization r = strategy.finalizeConnect(target(), Map.of("code", "c"));

        assertThat(r).isInstanceOf(ConnectFinalization.Failed.class);
        assertThat(((ConnectFinalization.Failed) r).failure()).isEqualTo(ConnectFailure.TOKEN_ROTATION_ON);
        assertThat(((ConnectFinalization.Failed) r).reason()).contains("token rotation");
    }

    @Test
    void finalize_missingTeam_returnsFailed() {
        when(oauthClient.exchangeCode(eq(APP), eq("c"), any()))
                .thenReturn(new OAuthV2Access(true, null, "xoxb", null, null, null));

        ConnectFinalization r = strategy.finalizeConnect(target(), Map.of("code", "c"));

        assertThat(r).isInstanceOf(ConnectFinalization.Failed.class);
        assertThat(((ConnectFinalization.Failed) r).reason()).contains("names no Slack workspace");
    }

    @Test
    void finalize_happyPath_returnsCompletedWithTeamConfigAndBearerToken() {
        when(oauthClient.botIdentity(eq("xoxb-abc")))
                .thenReturn(new SlackOAuthClient.BotIdentity(true, "T9", "U123", null, "https://sample.slack.com/"));
        when(oauthClient.exchangeCode(eq(APP), eq("c"), eq("https://app.test/api/oauth/callback/slack")))
                .thenReturn(new OAuthV2Access(
                        true,
                        null,
                        "xoxb-abc",
                        new OAuthV2Access.Team("T9", "Hephaestus Test"),
                        null,
                        null,
                        null,
                        "A1"));

        ConnectFinalization r = strategy.finalizeConnect(target(), Map.of("code", "c"));

        assertThat(r).isInstanceOf(ConnectFinalization.Completed.class);
        ConnectFinalization.Completed c = (ConnectFinalization.Completed) r;
        assertThat(c.providerAccountId()).isEqualTo("T9");
        assertThat(c.displayName()).isEqualTo("Hephaestus Test");
        assertThat(c.credentials()).isInstanceOf(BearerToken.class);
        assertThat(((BearerToken) c.credentials()).token()).isEqualTo("xoxb-abc");
        assertThat(c.config()).isInstanceOf(SlackConfig.class);
        SlackConfig cfg = (SlackConfig) c.config();
        assertThat(cfg.oauthAppId()).isEqualTo(APP.appId());
        assertThat(cfg.teamId()).isEqualTo("T9");
        assertThat(cfg.teamUrl()).isEqualTo("https://sample.slack.com/");
        assertThat(new SlackConfig("T9", null, null, null, null, "https://sample.slack.com.example.org/").teamUrl())
                .isNull();
        assertThat(cfg.teamName()).isEqualTo("Hephaestus Test");
        assertThat(cfg.botUserId()).isEqualTo("U123");
    }

    @Test
    void refusesAReplacedAppBeforeExchangingTheCode() {
        var other = new ConnectionTarget(IntegrationKind.SLACK, 42L, null, UUID.randomUUID());
        assertThat(strategy.finalizeConnect(other, Map.of("code", "one")))
                .isInstanceOf(ConnectFinalization.Failed.class);
        verifyNoInteractions(oauthClient);
    }

    @Test
    void refusesAnotherNativeAppBeforeUsingItsToken() {
        when(oauthClient.exchangeCode(eq(APP), eq("c"), any()))
                .thenReturn(new OAuthV2Access(
                        true, null, "test", new OAuthV2Access.Team("T9", "Team"), null, null, "U1", "A2"));
        assertThat(strategy.finalizeConnect(target(), Map.of("code", "c")))
                .isInstanceOf(ConnectFinalization.Failed.class);
        verify(oauthClient, Mockito.never()).botIdentity(any());
    }

    @Test
    void shouldNameTheTeamThatACallbackClaims() {
        assertThat(strategy.instanceNoun()).isEqualTo("Slack workspace");
        assertThat(strategy.claimedInstance(Map.of("team_id", "T1", "team", "T2")))
                .contains("T1");
        assertThat(strategy.claimedInstance(Map.of("team", "T2"))).contains("T2");
        assertThat(strategy.claimedInstance(Map.of("installation_id", "7"))).isEmpty();
    }

    @Test
    void shouldKeepRetentionWhenTheSameTeamIsAuthorizedAgain() {
        var current = new SlackConfig("T1", "U-OLD", "old", "Acme", 30);
        var verified = new SlackConfig("T1", "U-NEW", "new", "Renamed", null);
        assertThat(strategy.reauthorized(current, verified))
                .isEqualTo(new SlackConfig("T1", "U-NEW", "new", "Renamed", 30));

        var otherTeam = new SlackConfig("T2", "U-NEW", "new", "Other", null);
        assertThat(strategy.reauthorized(current, otherTeam)).isEqualTo(otherTeam);
    }

    @Test
    void initiate_buildsAuthorizeUrlWithLockedScopes() {
        // The initiating admin's actorRef must be woven into the OAuth state so the post-callback
        // connection audit row attributes the connect to them.
        when(oauthStates.issue(42L, IntegrationKind.SLACK, 42L, APP.appId()))
                .thenReturn(new SignedState("state-abc", STATE_EXPIRY));

        var redirect = strategy.initiate(new InitiateRequest(42L, IntegrationKind.SLACK, null, null, 42L));

        verify(oauthStates).issue(42L, IntegrationKind.SLACK, 42L, APP.appId());

        assertThat(redirect.state()).isEqualTo(new SignedState("state-abc", STATE_EXPIRY));
        String url = redirect.vendorUrl().toString();
        assertThat(url).startsWith("https://slack.com/oauth/v2/authorize?");
        assertThat(url).contains("chat%3Awrite");
        assertThat(url).doesNotContain("chat%3Awrite.public");
        assertThat(url).doesNotContain("team%3Aread");
        assertThat(url).contains("users%3Aread");
        assertThat(url).doesNotContain("users%3Aread.email");
        assertThat(url).contains("state=state-abc");
        assertThat(url).contains("client_id=client-id");
        assertThat(url).contains("redirect_uri=https%3A%2F%2Fapp.test%2Fapi%2Foauth%2Fcallback%2Fslack");
    }

    @Test
    void initiate_withoutClientId_failsFast() {
        SlackConnectionStrategy misconfigured = new SlackConnectionStrategy(
                oauthStates,
                oauthClient,
                changesWhen(() -> true),
                Mockito.mock(WorkspaceApps.class),
                new PublicApiUrls(AuthPropertiesFixture.defaults()));

        assertThatThrownBy(
                        () -> misconfigured.initiate(new InitiateRequest(42L, IntegrationKind.SLACK, null, null, 42L)))
                .isInstanceOf(InvalidInputException.class)
                .hasMessageContaining("Register a Slack app for this workspace");
    }

    @ParameterizedTest
    @CsvSource(
            value = {
                "https://api.example.test | https://api.example.test/api/oauth/callback/slack",
                "https://api.example.test/old | https://api.example.test/api/oauth/callback/slack",
                "http://localhost:8080 | http://localhost:8080/api/oauth/callback/slack"
            },
            delimiter = '|')
    void shouldUseTheSameCanonicalCallbackForAuthorizationAndCodeExchange(String issuer, String expected) {
        var callbackStrategy = new SlackConnectionStrategy(
                oauthStates,
                oauthClient,
                changesWhen(() -> true),
                apps,
                new PublicApiUrls(AuthPropertiesFixture.withIssuer(URI.create(issuer))));
        when(oauthStates.issue(42L, IntegrationKind.SLACK, 42L, APP.appId()))
                .thenReturn(new SignedState("state", STATE_EXPIRY));
        when(oauthClient.exchangeCode(APP, "code", expected)).thenThrow(new SlackOAuthException("invalid_code"));

        var redirect = callbackStrategy.initiate(new InitiateRequest(42L, IntegrationKind.SLACK, null, null, 42L));
        String encoded = Objects.requireNonNull(UriComponentsBuilder.fromUri(redirect.vendorUrl())
                .build()
                .getQueryParams()
                .getFirst("redirect_uri"));
        assertThat(URLDecoder.decode(encoded, StandardCharsets.UTF_8)).isEqualTo(expected);
        assertThat(callbackStrategy.finalizeConnect(target(), Map.of("code", "code")))
                .isInstanceOf(ConnectFinalization.Failed.class);
        verify(oauthClient).exchangeCode(APP, "code", expected);
    }
}

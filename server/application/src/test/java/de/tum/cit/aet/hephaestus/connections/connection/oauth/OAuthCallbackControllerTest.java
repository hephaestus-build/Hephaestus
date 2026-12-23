package de.tum.cit.aet.hephaestus.connections.connection.oauth;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.lenient;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import de.tum.cit.aet.hephaestus.accounts.identity.spi.IntegrationKind;
import de.tum.cit.aet.hephaestus.connections.TestTool;
import de.tum.cit.aet.hephaestus.connections.connection.ConnectAttempt;
import de.tum.cit.aet.hephaestus.connections.connection.Connection;
import de.tum.cit.aet.hephaestus.connections.connection.ConnectionCompletion;
import de.tum.cit.aet.hephaestus.connections.connection.ConnectionFixtures;
import de.tum.cit.aet.hephaestus.connections.connection.ConnectionState;
import de.tum.cit.aet.hephaestus.connections.connection.OAuthBrowserBinding;
import de.tum.cit.aet.hephaestus.connections.provider.ConnectFailure;
import de.tum.cit.aet.hephaestus.connections.provider.ConnectionConfig;
import de.tum.cit.aet.hephaestus.connections.provider.ConnectionStrategy.ConnectFinalization;
import de.tum.cit.aet.hephaestus.connections.provider.ConnectionStrategy.ConnectInitiation;
import de.tum.cit.aet.hephaestus.connections.provider.ConnectionTarget;
import de.tum.cit.aet.hephaestus.connections.provider.CredentialBundle.BearerToken;
import de.tum.cit.aet.hephaestus.connections.provider.DisconnectEffects.ProviderStep;
import de.tum.cit.aet.hephaestus.connections.provider.RedirectConnectionStrategy;
import de.tum.cit.aet.hephaestus.connections.provider.github.connection.GitHubAppConfig;
import de.tum.cit.aet.hephaestus.connections.provider.gitlab.connection.GitLabConfig;
import de.tum.cit.aet.hephaestus.connections.provider.outline.connection.OutlineConfig;
import de.tum.cit.aet.hephaestus.connections.provider.slack.SlackConfig;
import de.tum.cit.aet.hephaestus.platform.errors.AccessForbiddenException;
import de.tum.cit.aet.hephaestus.platform.errors.EntityNotFoundException;
import de.tum.cit.aet.hephaestus.platform.errors.MaintenanceInProgressException;
import de.tum.cit.aet.hephaestus.platform.errors.PublicAddressNotConfirmedException;
import de.tum.cit.aet.hephaestus.testconfig.BaseUnitTest;
import jakarta.servlet.http.Cookie;
import jakarta.servlet.http.HttpServletRequest;
import java.time.Instant;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.mockito.ArgumentCaptor;
import org.mockito.Mock;
import org.mockito.MockitoAnnotations;
import org.springframework.dao.CannotAcquireLockException;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ProblemDetail;
import org.springframework.http.ResponseEntity;
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.test.util.ReflectionTestUtils;

/**
 * Pure unit tests for {@link OAuthCallbackController} — no Spring context, no MockMvc.
 *
 * <p>Verifies the security-critical paths (state HMAC mismatch, kind mismatch, vendor
 * cancellation) AND the happy path (state consumed → strategy finalize →
 * ACTIVE transition → 302 to success URL). The Spring routing layer + the
 * {@code @PreAuthorize("permitAll()")} wiring are covered by the architecture tests
 * + the SecurityConfig {@code securityMatcher} that pins {@code /oauth/callback/**}
 * to the permit-all worker chain.
 */
class OAuthCallbackControllerTest extends BaseUnitTest {

    private static final OAuthCallbackProperties PROPS =
            new OAuthCallbackProperties("/integrations?status=success", null);

    @Mock
    private OAuthStateService oauthStateService;

    @Mock
    private ConnectionCompletion callbackService;

    private final MockHttpServletResponse servletResponse = new MockHttpServletResponse();
    private FakeStrategy slackStrategy;
    private OAuthCallbackController controller;

    @BeforeEach
    void setUp() {
        MockitoAnnotations.openMocks(this);
        lenient().when(callbackService.workspaceSlug(42L)).thenReturn("team");
        slackStrategy = new FakeStrategy(IntegrationKind.SLACK);
        slackStrategy.returnsToWorkspace = true;
        controller = new OAuthCallbackController(
                oauthStateService,
                callbackService,
                List.of(slackStrategy, new FakeStrategy(IntegrationKind.GITHUB)),
                PROPS);
    }

    @Test
    void happyPath_slackCompleted_transitionsAndRedirects() {
        String state = "signed-state-token";
        ConnectAttempt binding = new ConnectAttempt(42L, IntegrationKind.SLACK, Instant.now(), 42L);
        when(oauthStateService.consume(state)).thenReturn(binding);

        Connection unconnected = newConnection(7L, 42L, IntegrationKind.SLACK, null, ConnectionState.DISCONNECTED);
        when(callbackService.findAttemptConnection(any())).thenReturn(unconnected);
        when(callbackService.completeConnection(any(Connection.class), any(), anyLong()))
                .thenAnswer(inv -> {
                    Connection c = inv.getArgument(0);
                    ConnectionFixtures.reachState(c, ConnectionState.ACTIVE);
                    return c;
                });

        slackStrategy.nextFinalization =
                new ConnectFinalization.Completed("T123ABC", new BearerToken("xoxb-fake", null), "Acme Workspace");

        Map<String, String> allParams = new HashMap<>();
        allParams.put("code", "vendor-code");
        allParams.put("state", state);

        ResponseEntity<?> response =
                controller.handleCallback("slack", state, null, allParams, htmlRequest(), servletResponse);

        assertThat(response.getStatusCode()).isEqualTo(HttpStatus.FOUND);
        assertThat(response.getHeaders().getLocation()).isNotNull();
        var location0 = response.getHeaders().getLocation();
        assertNotNull(location0);
        assertThat(location0.toString()).isEqualTo(PROPS.successRedirect() + "&workspaceSlug=team");

        ArgumentCaptor<ConnectFinalization.Completed> completed =
                ArgumentCaptor.forClass(ConnectFinalization.Completed.class);
        verify(callbackService).completeConnection(eq(unconnected), completed.capture(), eq(42L));
        assertThat(completed.getValue().providerAccountId()).isEqualTo("T123ABC");
        assertThat(completed.getValue().displayName()).isEqualTo("Acme Workspace");

        // The strategy's finalize must NOT see the state param — the controller scrubs it
        // before handoff so vendors don't accidentally double-log.
        assertThat(slackStrategy.lastCallbackParams).doesNotContainKey("state");
        assertThat(slackStrategy.lastCallbackParams).containsEntry("code", "vendor-code");
        assertThat(slackStrategy.lastTarget).isEqualTo(new ConnectionTarget(IntegrationKind.SLACK, 42L, 7L));
    }

    @Test
    void shouldCompleteAFirstConnectionThatHasNoRowYet() {
        String state = "signed-state-token";
        ConnectAttempt binding = new ConnectAttempt(42L, IntegrationKind.SLACK, Instant.now(), 42L);
        when(oauthStateService.consume(state)).thenReturn(binding);
        var completed = new ConnectFinalization.Completed("T123", new BearerToken("tok", null), "Acme Workspace");
        slackStrategy.nextFinalization = completed;

        ResponseEntity<?> response = controller.handleCallback(
                "slack", state, null, Map.of("code", "c", "state", state), htmlRequest(), servletResponse);

        assertThat(response.getHeaders().getLocation()).hasToString(PROPS.successRedirect() + "&workspaceSlug=team");
        assertThat(slackStrategy.lastTarget).isEqualTo(new ConnectionTarget(IntegrationKind.SLACK, 42L, null));
        verify(callbackService).completeFirstConnection(binding, completed);
        verify(callbackService, never()).completeConnection(any(), any(), anyLong());
    }

    @Test
    void vendorError_jsonRequest_returns400WithStructuredJson() {
        ResponseEntity<?> response = controller.handleCallback(
                "slack",
                /* state */ null,
                "access_denied",
                Map.of("error", "access_denied", "error_description", "The user denied the request"),
                jsonRequest(),
                servletResponse);

        assertThat(response.getStatusCode()).isEqualTo(HttpStatus.BAD_REQUEST);
        assertThat(response.getHeaders().getContentType()).isEqualTo(MediaType.APPLICATION_PROBLEM_JSON);
        ProblemDetail body = (ProblemDetail) response.getBody();
        assertThat(body).isNotNull();
        assertThat(body.getProperties()).containsEntry("callbackError", "access_denied");
        assertThat(body.getDetail()).isEqualTo("You cancelled the connection. Start it again to connect.");

        // An unbound callback cannot name a return workspace.
        verify(oauthStateService, never()).consume(any());
        // Strategy never called.
        assertThat(slackStrategy.finalizeCalls).isEqualTo(0);
        verify(callbackService, never()).findAttemptConnection(any());
    }

    @Test
    void shouldNotSpendAStateWhenAnotherBrowserCancelsTheSlackConnect() {
        HttpServletRequest otherBrowser = mock(HttpServletRequest.class);
        lenient().when(otherBrowser.getHeader(HttpHeaders.ACCEPT)).thenReturn("text/html");

        var answer = controller.handleCallback(
                "slack", "signed-state", "access_denied", Map.of(), otherBrowser, servletResponse);

        assertThat(String.valueOf(answer.getHeaders().getLocation()))
                .contains("reason=access_denied")
                .doesNotContain("workspaceSlug");
        verify(oauthStateService, never()).consume(any());
    }

    @Test
    void cancelledSlackConnectReturnsToTheWorkspaceBoundBySignedState() {
        when(oauthStateService.consume("signed-state"))
                .thenReturn(new ConnectAttempt(42L, IntegrationKind.SLACK, Instant.now(), 42L));
        var response = controller.handleCallback(
                "slack",
                "signed-state",
                "access_denied",
                Map.of("workspaceSlug", "forged-team"),
                htmlRequest(),
                servletResponse);
        assertThat(response.getHeaders().getLocation())
                .hasToString("/integrations?status=error&reason=access_denied&kind=SLACK&workspaceSlug=team");
        verify(callbackService, never()).findAttemptConnection(any());
    }

    @Test
    void vendorCancellationKeepsItsReasonWhenStateExpired() {
        when(oauthStateService.consume("expired")).thenThrow(new IllegalArgumentException("Expired state"));
        var response = controller.handleCallback(
                "slack", "expired", "access_denied", Map.of(), htmlRequest(), servletResponse);
        assertThat(response.getHeaders().getLocation())
                .hasToString(PROPS.resolvedFailureRedirect() + "&reason=access_denied&kind=SLACK");
        verify(callbackService, never()).findAttemptConnection(any());
    }

    @Test
    void shouldConnectNothingAndSayWhyWhenTheAccountIsBusy() {
        when(oauthStateService.consume("signed-state")).thenThrow(new CannotAcquireLockException("lock timeout"));

        var refused =
                controller.handleCallback("slack", "signed-state", null, Map.of(), htmlRequest(), servletResponse);
        assertThat(String.valueOf(refused.getHeaders().getLocation()))
                .isEqualTo(PROPS.resolvedFailureRedirect() + "&reason=busy&kind=SLACK");
        verify(callbackService, never()).requireAdmin(any());

        var cancelled = controller.handleCallback(
                "slack", "signed-state", "access_denied", Map.of(), htmlRequest(), servletResponse);
        assertThat(String.valueOf(cancelled.getHeaders().getLocation())).contains("reason=access_denied");
    }

    @Test
    void vendorCancellationDoesNotRequireStateForOtherIntegrations() {
        var response = controller.handleCallback(
                "github", "expired", "access_denied", Map.of(), htmlRequest(), servletResponse);
        assertThat(response.getHeaders().getLocation())
                .hasToString(PROPS.resolvedFailureRedirect() + "&reason=access_denied&kind=GITHUB");
        verify(oauthStateService, never()).consume(any());
    }

    @Test
    void shouldKeepTheOutcomeOutsideTheWorkspaceWhenTheAdapterDoesNotReturnThere() {
        slackStrategy.returnsToWorkspace = false;
        when(oauthStateService.consume("signed-state"))
                .thenReturn(new ConnectAttempt(42L, IntegrationKind.SLACK, Instant.now(), 42L));
        slackStrategy.nextFinalization = new ConnectFinalization.Completed("T1", new BearerToken("tok", null), "Acme");

        var completed =
                controller.handleCallback("slack", "signed-state", null, Map.of(), htmlRequest(), servletResponse);
        assertThat(completed.getHeaders().getLocation()).hasToString(PROPS.successRedirect());

        // A cancellation then needs no workspace, so it leaves the state usable.
        var cancelled = controller.handleCallback(
                "slack", "slack-state", "access_denied", Map.of(), htmlRequest(), servletResponse);
        assertThat(Objects.requireNonNull(cancelled.getHeaders().getLocation()).toString())
                .contains("reason=access_denied")
                .doesNotContain("workspaceSlug");
        verify(oauthStateService, never()).consume("slack-state");
    }

    /** A purge can commit before the provider is asked, or while it answers. */
    @ParameterizedTest
    @ValueSource(booleans = {false, true})
    void shouldAnswerThatTheWorkspaceIsGoneAfterItsPurge(boolean whileTheProviderAnswers) {
        ConnectAttempt binding = new ConnectAttempt(42L, IntegrationKind.SLACK, Instant.now(), 42L);
        when(oauthStateService.consume("s")).thenReturn(binding);
        slackStrategy.nextFinalization = new ConnectFinalization.Completed("T1", new BearerToken("t", null), null);
        var gone = new EntityNotFoundException("Workspace", 42L);
        if (whileTheProviderAnswers)
            when(callbackService.completeFirstConnection(any(), any())).thenThrow(gone);
        else doThrow(gone).when(callbackService).requireAdmin(binding);

        assertThat(slackCallback(jsonRequest()).getStatusCode()).isEqualTo(HttpStatus.NOT_FOUND);
        assertThat(String.valueOf(slackCallback(htmlRequest()).getHeaders().getLocation()))
                .contains("reason=workspace_not_found")
                .doesNotContain("workspaceSlug");
        assertThat(slackStrategy.finalizeCalls).isEqualTo(whileTheProviderAnswers ? 2 : 0);
    }

    @Test
    void deletedWorkspaceReturnsFailureInsteadOfThrowing() {
        when(oauthStateService.consume("signed-state"))
                .thenReturn(new ConnectAttempt(42L, IntegrationKind.SLACK, Instant.now(), 42L));
        when(callbackService.workspaceSlug(42L)).thenThrow(new EntityNotFoundException("Workspace", 42L));
        var response = controller.handleCallback(
                "slack", "signed-state", "access_denied", Map.of(), htmlRequest(), servletResponse);
        var location = response.getHeaders().getLocation();
        assertNotNull(location);
        assertThat(location.toString()).contains("reason=workspace_not_found").doesNotContain("workspaceSlug=");
    }

    @Test
    void vendorError_browserRequest_redirectsToFailure() {
        ResponseEntity<?> response = controller.handleCallback(
                "slack",
                null,
                "access_denied",
                Map.of("error", "access_denied", "error_description", "The user denied the request"),
                htmlRequest(),
                servletResponse);

        assertThat(response.getStatusCode()).isEqualTo(HttpStatus.FOUND);
        var location1 = response.getHeaders().getLocation();
        assertNotNull(location1);
        String location = location1.toString();
        assertThat(location).contains("status=error");
        assertThat(location).contains("reason=access_denied");
        assertThat(location).contains("kind=SLACK");
        verify(oauthStateService, never()).consume(any());
        assertThat(slackStrategy.finalizeCalls).isEqualTo(0);
    }

    @Test
    void missingState_jsonRequest_returns400() {
        ResponseEntity<?> response =
                controller.handleCallback("slack", null, null, Map.of("code", "code"), jsonRequest(), servletResponse);
        assertThat(response.getStatusCode()).isEqualTo(HttpStatus.BAD_REQUEST);
        ProblemDetail body = (ProblemDetail) response.getBody();
        assertThat(body).isNotNull();
        assertThat(body.getProperties()).containsEntry("callbackError", "missing_state");
    }

    @Test
    void missingState_browserRequest_redirects() {
        ResponseEntity<?> response =
                controller.handleCallback("slack", null, null, Map.of("code", "code"), htmlRequest(), servletResponse);
        assertThat(response.getStatusCode()).isEqualTo(HttpStatus.FOUND);
        var location2 = response.getHeaders().getLocation();
        assertNotNull(location2);
        assertThat(location2.toString()).contains("reason=missing_state");
    }

    @Test
    void badState_jsonRequest_returns400() {
        when(oauthStateService.consume("tampered"))
                .thenThrow(new IllegalArgumentException("The signature of the OAuth state is not correct."));

        ResponseEntity<?> response = controller.handleCallback(
                "slack", "tampered", null, Map.of("code", "c", "state", "tampered"), jsonRequest(), servletResponse);

        assertThat(response.getStatusCode()).isEqualTo(HttpStatus.BAD_REQUEST);
        ProblemDetail body = (ProblemDetail) response.getBody();
        assertThat(body).isNotNull();
        assertThat(body.getProperties()).containsEntry("callbackError", "invalid_state");
        assertThat(body.getDetail())
                .isEqualTo("This connection link expired or was already used. Start the connection again.");
        // Critical: strategy NEVER invoked when the state is bad.
        assertThat(slackStrategy.finalizeCalls).isEqualTo(0);
        verify(callbackService, never()).findAttemptConnection(any());
    }

    @Test
    void stateKindMismatch_jsonRequest_returns400() {
        // State issued for SLACK; replayed against /oauth/callback/github.
        ConnectAttempt binding = new ConnectAttempt(42L, IntegrationKind.SLACK, Instant.now(), 42L);
        when(oauthStateService.consume("slack-state")).thenReturn(binding);

        ResponseEntity<?> response = controller.handleCallback(
                "github",
                "slack-state",
                null,
                Map.of("code", "c", "state", "slack-state"),
                jsonRequest(),
                servletResponse);

        assertThat(response.getStatusCode()).isEqualTo(HttpStatus.BAD_REQUEST);
        ProblemDetail body = (ProblemDetail) response.getBody();
        assertThat(body).isNotNull();
        assertThat(body.getProperties()).containsEntry("callbackError", "kind_mismatch");
        assertThat(body.getDetail())
                .isEqualTo("This connection link belongs to another integration. Start the connection again.");
        assertThat(slackStrategy.finalizeCalls).isEqualTo(0);
        verify(callbackService, never()).findAttemptConnection(any());
    }

    @Test
    void finalizeFailed_jsonRequest_returns400() {
        ConnectAttempt binding = new ConnectAttempt(42L, IntegrationKind.SLACK, Instant.now(), 42L);
        when(oauthStateService.consume("s")).thenReturn(binding);
        Connection unconnected = newConnection(7L, 42L, IntegrationKind.SLACK, null, ConnectionState.DISCONNECTED);
        when(callbackService.findAttemptConnection(any())).thenReturn(unconnected);

        slackStrategy.nextFinalization =
                new ConnectFinalization.Failed("Slack refused the connection. Start it again.");

        ResponseEntity<?> response = controller.handleCallback(
                "slack", "s", null, Map.of("code", "c", "state", "s"), jsonRequest(), servletResponse);

        assertThat(response.getStatusCode()).isEqualTo(HttpStatus.BAD_REQUEST);
        ProblemDetail body = (ProblemDetail) response.getBody();
        assertThat(body).isNotNull();
        assertThat(body.getProperties()).containsEntry("callbackError", "finalize_failed");
        assertThat(body.getDetail()).isEqualTo("Slack refused the connection. Start it again.");
        // No completion issued on a Failed result.
        verify(callbackService, never()).completeConnection(any(), any(), anyLong());
    }

    @Test
    void finalizeFailed_browserRequest_redirects() {
        ConnectAttempt binding = new ConnectAttempt(42L, IntegrationKind.SLACK, Instant.now(), 42L);
        when(oauthStateService.consume("s")).thenReturn(binding);
        Connection unconnected = newConnection(7L, 42L, IntegrationKind.SLACK, null, ConnectionState.DISCONNECTED);
        when(callbackService.findAttemptConnection(any())).thenReturn(unconnected);

        slackStrategy.nextFinalization =
                new ConnectFinalization.Failed(ConnectFailure.APP_REFUSED, "vendor rejected the code");

        ResponseEntity<?> response = controller.handleCallback(
                "slack", "s", null, Map.of("code", "c", "state", "s"), htmlRequest(), servletResponse);

        assertThat(response.getStatusCode()).isEqualTo(HttpStatus.FOUND);
        var location3 = response.getHeaders().getLocation();
        assertNotNull(location3);
        String location = location3.toString();
        assertThat(location)
                .contains("status=error")
                .contains("reason=app_refused")
                .doesNotContain("vendor")
                .contains("kind=SLACK");
        verify(callbackService, never()).completeConnection(any(), any(), anyLong());
    }

    @Test
    void shouldAnswerThatHephaestusIsUpdatingWhileAMigrationRuns() {
        ConnectAttempt binding = new ConnectAttempt(42L, IntegrationKind.SLACK, Instant.now(), 42L);
        when(oauthStateService.consume("s")).thenReturn(binding);
        when(callbackService.findAttemptConnection(any())).thenThrow(new MaintenanceInProgressException());

        ResponseEntity<?> response = controller.handleCallback(
                "slack", "s", null, Map.of("code", "c", "state", "s"), jsonRequest(), servletResponse);
        assertThat(response.getStatusCode()).isEqualTo(HttpStatus.SERVICE_UNAVAILABLE);
        ProblemDetail body = (ProblemDetail) response.getBody();
        assertThat(body).isNotNull();
        assertThat(body.getProperties()).containsEntry("callbackError", "maintenance");
        verify(callbackService, never()).completeConnection(any(), any(), anyLong());
    }

    @Test
    void shouldAnswerThatAnInstanceAdminMustConfirmTheAddressWhenTheExchangeMayNotStart() {
        ConnectAttempt binding = new ConnectAttempt(42L, IntegrationKind.SLACK, Instant.now(), 42L);
        when(oauthStateService.consume("s")).thenReturn(binding);
        Connection unconnected = newConnection(7L, 42L, IntegrationKind.SLACK, null, ConnectionState.DISCONNECTED);
        when(callbackService.findAttemptConnection(any())).thenReturn(unconnected);

        slackStrategy.throwOnFinalize = new PublicAddressNotConfirmedException();

        ResponseEntity<?> response = controller.handleCallback(
                "slack", "s", null, Map.of("code", "c", "state", "s"), jsonRequest(), servletResponse);
        assertThat(response.getStatusCode()).isEqualTo(HttpStatus.CONFLICT);
        ProblemDetail body = (ProblemDetail) response.getBody();
        assertThat(body).isNotNull();
        assertThat(body.getProperties()).containsEntry("callbackError", "public_address_not_confirmed");
        assertThat(body.getDetail()).contains("instance admin must confirm this server's address");
        verify(callbackService, never()).completeConnection(any(), any(), anyLong());
    }

    @Test
    void finalizeThrows_jsonRequest_returns400() {
        ConnectAttempt binding = new ConnectAttempt(42L, IntegrationKind.SLACK, Instant.now(), 42L);
        when(oauthStateService.consume("s")).thenReturn(binding);
        Connection unconnected = newConnection(7L, 42L, IntegrationKind.SLACK, null, ConnectionState.DISCONNECTED);
        when(callbackService.findAttemptConnection(any())).thenReturn(unconnected);

        slackStrategy.throwOnFinalize = new RuntimeException("vendor 500");

        ResponseEntity<?> response = controller.handleCallback(
                "slack", "s", null, Map.of("code", "c", "state", "s"), jsonRequest(), servletResponse);
        assertThat(response.getStatusCode()).isEqualTo(HttpStatus.BAD_REQUEST);
        ProblemDetail body = (ProblemDetail) response.getBody();
        assertThat(body).isNotNull();
        assertThat(body.getProperties()).containsEntry("callbackError", "strategy_error");
    }

    @Test
    void shouldSendAProviderInitiatedCallbackHomeWithoutConnectingAnything() {
        slackStrategy.providerInitiatedLanding = "/";

        ResponseEntity<?> response = controller.handleCallback(
                "slack",
                null,
                null,
                Map.of("installation_id", "4242", "setup_action", "install"),
                htmlRequest(),
                servletResponse);

        assertThat(response.getStatusCode()).isEqualTo(HttpStatus.FOUND);
        assertThat(response.getHeaders().getLocation()).hasToString("/");
        assertThat(slackStrategy.finalizeCalls).isZero();
        verify(oauthStateService, never()).consume(any());
        verify(callbackService, never()).findAttemptConnection(any());
    }

    @Test
    void shouldStillRequireStateWhenTheStrategyDoesNotRecognizeTheCallback() {
        ResponseEntity<?> response = controller.handleCallback(
                "slack", null, null, Map.of("installation_id", "4242", "code", "c"), jsonRequest(), servletResponse);

        assertThat(response.getStatusCode()).isEqualTo(HttpStatus.BAD_REQUEST);
        ProblemDetail body = (ProblemDetail) response.getBody();
        assertThat(body).isNotNull();
        assertThat(body.getProperties()).containsEntry("callbackError", "missing_state");
    }

    @Test
    void shouldReportAnInstanceConnectedElsewhereAsAConflict() {
        ConnectAttempt binding = new ConnectAttempt(42L, IntegrationKind.SLACK, Instant.now(), 5L);
        when(oauthStateService.consume("s")).thenReturn(binding);
        Connection unconnected = newConnection(7L, 42L, IntegrationKind.SLACK, null, ConnectionState.DISCONNECTED);
        when(callbackService.findAttemptConnection(any())).thenReturn(unconnected);
        slackStrategy.nextFinalization = new ConnectFinalization.Completed("T1", new BearerToken("t", null), null);
        when(callbackService.completeConnection(any(), any(), anyLong()))
                .thenThrow(new ConnectionCompletion.InstanceConnectedElsewhereException("Held elsewhere.", null));

        ResponseEntity<?> response = controller.handleCallback(
                "slack", "s", null, Map.of("code", "c", "state", "s"), jsonRequest(), servletResponse);

        assertThat(response.getStatusCode()).isEqualTo(HttpStatus.CONFLICT);
        ProblemDetail body = (ProblemDetail) response.getBody();
        assertThat(body).isNotNull();
        assertThat(body.getDetail()).isEqualTo("Held elsewhere.");
        assertThat(body.getProperties()).containsEntry("callbackError", "connected_elsewhere");
        assertThat(slackCallback(htmlRequest()).getHeaders().getLocation())
                .hasParameter("reason", "connected_elsewhere")
                .hasNoParameter("description");
    }

    @Test
    void shouldAskTheProviderNothingWhenTheAccountMayNoLongerConnect() {
        ConnectAttempt binding = new ConnectAttempt(42L, IntegrationKind.SLACK, Instant.now(), 5L);
        when(oauthStateService.consume("s")).thenReturn(binding);
        doThrow(new AccessForbiddenException("no longer an admin"))
                .when(callbackService)
                .requireAdmin(binding);

        ResponseEntity<?> response = controller.handleCallback(
                "slack", "s", null, Map.of("code", "c", "state", "s"), jsonRequest(), servletResponse);

        assertNotAllowed(response);
        assertThat(slackStrategy.finalizeCalls).isEqualTo(0);
        // That the connection changed in the meantime is no answer for this person.
        verify(callbackService, never()).findAttemptConnection(any());
        verify(callbackService, never()).completeFirstConnection(any(), any());
    }

    @Test
    void shouldRefuseTheCompletionWhenTheAccountMayNoLongerConnect() {
        ConnectAttempt binding = new ConnectAttempt(42L, IntegrationKind.SLACK, Instant.now(), 5L);
        when(oauthStateService.consume("s")).thenReturn(binding);
        slackStrategy.nextFinalization = new ConnectFinalization.Completed("T1", new BearerToken("t", null), null);
        when(callbackService.completeFirstConnection(any(), any()))
                .thenThrow(new AccessForbiddenException("no longer an admin"));

        assertNotAllowed(controller.handleCallback(
                "slack", "s", null, Map.of("code", "c", "state", "s"), jsonRequest(), servletResponse));
        // The integration page of the workspace does not open for this person, so the redirect names no workspace.
        var redirect = controller.handleCallback(
                "slack", "s", null, Map.of("code", "c", "state", "s"), htmlRequest(), servletResponse);
        assertThat(String.valueOf(redirect.getHeaders().getLocation()))
                .contains("reason=not_allowed")
                .doesNotContain("workspaceSlug");
    }

    @Test
    void shouldSendThePersonBackWhenTheWorkspaceStaysBusy() {
        ConnectAttempt binding = new ConnectAttempt(42L, IntegrationKind.SLACK, Instant.now(), 5L);
        when(oauthStateService.consume("s")).thenReturn(binding);
        when(callbackService.workspaceSlug(42L)).thenReturn("intro-course");
        slackStrategy.nextFinalization = new ConnectFinalization.Completed("T1", new BearerToken("t", null), null);
        var busy = new CannotAcquireLockException("canceling statement due to lock timeout");
        doThrow(busy).doNothing().when(callbackService).requireAdmin(binding);
        when(callbackService.completeFirstConnection(any(), any())).thenThrow(busy);

        assertBusy(slackCallback(htmlRequest()));
        assertThat(slackStrategy.finalizeCalls).isEqualTo(0);
        assertBusy(slackCallback(htmlRequest()));
        assertThat(slackStrategy.finalizeCalls).isEqualTo(1);
        assertThat(slackCallback(jsonRequest()).getStatusCode()).isEqualTo(HttpStatus.CONFLICT);
    }

    private ResponseEntity<?> slackCallback(HttpServletRequest request) {
        return controller.handleCallback(
                "slack", "s", null, Map.of("code", "c", "state", "s"), request, servletResponse);
    }

    private static void assertBusy(ResponseEntity<?> response) {
        assertThat(response.getStatusCode()).isEqualTo(HttpStatus.FOUND);
        assertThat(String.valueOf(response.getHeaders().getLocation()))
                .contains("reason=busy", "workspaceSlug=intro-course");
    }

    private static void assertNotAllowed(ResponseEntity<?> response) {
        assertThat(response.getStatusCode()).isEqualTo(HttpStatus.FORBIDDEN);
        ProblemDetail body = (ProblemDetail) response.getBody();
        assertThat(body).isNotNull();
        assertThat(body.getProperties()).containsEntry("callbackError", "not_allowed");
        assertThat(body.getDetail())
                .isEqualTo(
                        "You can no longer connect integrations in this workspace. Ask a workspace admin to connect it.");
    }

    @Test
    void shouldResolveALandingInTheApplicationTheSuccessRedirectPointsInto() {
        var properties = new OAuthCallbackProperties("https://app.example.com/integrations?status=success", null);
        assertThat(properties.applicationUrl("/")).isEqualTo("https://app.example.com/");
        assertThat(properties.applicationUrl("/github/installations/7/setup?code=a"))
                .isEqualTo("https://app.example.com/github/installations/7/setup?code=a");
    }

    @Test
    void completeConnection_transitionGuardRejects_jsonRequest_returns409() {
        ConnectAttempt binding = new ConnectAttempt(42L, IntegrationKind.SLACK, Instant.now(), 42L);
        when(oauthStateService.consume("s")).thenReturn(binding);
        Connection unconnected = newConnection(7L, 42L, IntegrationKind.SLACK, null, ConnectionState.DISCONNECTED);
        when(callbackService.findAttemptConnection(any())).thenReturn(unconnected);
        slackStrategy.nextFinalization = new ConnectFinalization.Completed("T1", new BearerToken("t", null), null);
        when(callbackService.completeConnection(any(), any(), anyLong()))
                .thenThrow(new IllegalStateException("Connection 7 cannot change from DISCONNECTED to ACTIVE."));

        ResponseEntity<?> response = controller.handleCallback(
                "slack", "s", null, Map.of("code", "c", "state", "s"), jsonRequest(), servletResponse);

        assertThat(response.getStatusCode()).isEqualTo(HttpStatus.CONFLICT);
        ProblemDetail body = (ProblemDetail) response.getBody();
        assertThat(body).isNotNull();
        assertThat(body.getProperties()).containsEntry("callbackError", "transition_conflict");
    }

    @Test
    void completeConnection_transitionGuardRejects_browserRequest_redirects() {
        ConnectAttempt binding = new ConnectAttempt(42L, IntegrationKind.SLACK, Instant.now(), 42L);
        when(oauthStateService.consume("s")).thenReturn(binding);
        Connection unconnected = newConnection(7L, 42L, IntegrationKind.SLACK, null, ConnectionState.DISCONNECTED);
        when(callbackService.findAttemptConnection(any())).thenReturn(unconnected);
        slackStrategy.nextFinalization = new ConnectFinalization.Completed("T1", new BearerToken("t", null), null);
        when(callbackService.completeConnection(any(), any(), anyLong()))
                .thenThrow(new IllegalStateException("Connection 7 cannot change from DISCONNECTED to ACTIVE."));

        ResponseEntity<?> response = controller.handleCallback(
                "slack", "s", null, Map.of("code", "c", "state", "s"), htmlRequest(), servletResponse);

        assertThat(response.getStatusCode()).isEqualTo(HttpStatus.FOUND);
        var location4 = response.getHeaders().getLocation();
        assertNotNull(location4);
        assertThat(location4.toString()).contains("reason=transition_conflict");
    }

    @Test
    void unknownKind_jsonRequest_returns404() {
        ResponseEntity<?> response = controller.handleCallback(
                "bitbucket", "s", null, Map.of("code", "c", "state", "s"), jsonRequest(), servletResponse);
        assertThat(response.getStatusCode()).isEqualTo(HttpStatus.NOT_FOUND);
        ProblemDetail body = (ProblemDetail) response.getBody();
        assertThat(body).isNotNull();
        assertThat(body.getProperties()).containsEntry("callbackError", "unknown_kind");
        verify(oauthStateService, never()).consume(any());
    }

    @Test
    void unknownKind_browserRequest_redirects() {
        ResponseEntity<?> response = controller.handleCallback(
                "bitbucket", "s", null, Map.of("code", "c", "state", "s"), htmlRequest(), servletResponse);
        assertThat(response.getStatusCode()).isEqualTo(HttpStatus.FOUND);
        var location5 = response.getHeaders().getLocation();
        assertNotNull(location5);
        assertThat(location5.toString()).contains("reason=unknown_kind");
    }

    /** Figma has no redirect today. No shared code names it here, so its adapter alone opens the address. */
    @Test
    void shouldServeTheCallbackOfAnyProviderWhenItsAdapterRedirects() {
        var figma = new FakeStrategy(IntegrationKind.FIGMA);
        figma.providerInitiatedLanding = "/";
        var figmaOnly = new OAuthCallbackController(oauthStateService, callbackService, List.of(figma), PROPS);

        var served = figmaOnly.callbackGet("figma", Map.of(), htmlRequest(), servletResponse);
        var refused = figmaOnly.callbackGet("slack", Map.of(), jsonRequest(), servletResponse);

        assertThat(served.getHeaders().getLocation()).hasToString(PROPS.applicationUrl("/"));
        assertThat(refused.getStatusCode()).isEqualTo(HttpStatus.NOT_FOUND);
        assertThat(refused.getBody())
                .isInstanceOfSatisfying(
                        ProblemDetail.class,
                        problem -> assertThat(problem.getProperties()).containsEntry("callbackError", "unknown_kind"));
    }

    @Test
    void postCallback_sharesGetHandler() {
        ConnectAttempt binding = new ConnectAttempt(42L, IntegrationKind.SLACK, Instant.now(), 42L);
        when(oauthStateService.consume("s")).thenReturn(binding);
        Connection unconnected = newConnection(7L, 42L, IntegrationKind.SLACK, null, ConnectionState.DISCONNECTED);
        when(callbackService.findAttemptConnection(any())).thenReturn(unconnected);
        when(callbackService.completeConnection(any(), any(), anyLong())).thenReturn(unconnected);
        slackStrategy.nextFinalization = new ConnectFinalization.Completed("T1", new BearerToken("t", null), null);

        ResponseEntity<?> response =
                controller.callbackPost("slack", Map.of("code", "c", "state", "s"), htmlRequest(), servletResponse);

        assertThat(response.getStatusCode()).isEqualTo(HttpStatus.FOUND);
        var location6 = response.getHeaders().getLocation();
        assertNotNull(location6);
        assertThat(location6.toString()).isEqualTo(PROPS.successRedirect() + "&workspaceSlug=team");
        verify(callbackService).completeConnection(any(), any(), anyLong());
    }

    @Test
    void duplicateStrategy_throwsAtWiringTime() {
        FakeStrategy a = new FakeStrategy(IntegrationKind.SLACK);
        FakeStrategy b = new FakeStrategy(IntegrationKind.SLACK);
        assertThatThrownBy(() -> new OAuthCallbackController(oauthStateService, callbackService, List.of(a, b), PROPS))
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("Duplicate RedirectConnectionStrategy");
    }

    /** Browser request: {@code Accept: text/html,...} (typical browser default). */
    @Test
    void shouldRefuseACallbackInABrowserThatDidNotStartTheFlowAndKeepItsState() {
        HttpServletRequest otherBrowser = mock(HttpServletRequest.class);
        lenient().when(otherBrowser.getHeader(HttpHeaders.ACCEPT)).thenReturn("text/html");

        ResponseEntity<?> answer = controller.handleCallback(
                "slack",
                "signed-state",
                null,
                Map.of("code", "c", "state", "signed-state"),
                otherBrowser,
                servletResponse);

        assertThat(answer.getStatusCode()).isEqualTo(HttpStatus.FOUND);
        assertThat(String.valueOf(answer.getHeaders().getLocation())).contains("reason=browser_unconfirmed");
        // The browser that started the flow can still finish it.
        verify(oauthStateService, never()).consume(any());
        assertThat(slackStrategy.finalizeCalls).isZero();
    }

    @Test
    void shouldRefuseACookieForAnotherFlow() {
        HttpServletRequest otherFlow = mock(HttpServletRequest.class);
        lenient().when(otherFlow.getHeader(HttpHeaders.ACCEPT)).thenReturn("application/json");
        lenient().when(otherFlow.getCookies()).thenReturn(new Cookie[] {
            new Cookie(OAuthBrowserBinding.cookieName("signed-state"), OAuthBrowserBinding.cookieValue("other"))
        });

        ResponseEntity<?> answer = controller.handleCallback(
                "slack", "signed-state", null, Map.of("code", "c"), otherFlow, servletResponse);

        assertThat(answer.getStatusCode()).isEqualTo(HttpStatus.BAD_REQUEST);
        verify(oauthStateService, never()).consume(any());
    }

    @Test
    void shouldEndTheBrowserBindingOnTheCallback() {
        when(oauthStateService.consume("signed-state")).thenThrow(new IllegalArgumentException("expired"));

        controller.handleCallback("slack", "signed-state", null, Map.of("code", "c"), htmlRequest(), servletResponse);

        Cookie cleared = servletResponse.getCookie(OAuthBrowserBinding.cookieName("signed-state"));
        assertNotNull(cleared);
        assertThat(cleared.getMaxAge()).isZero();
    }

    /** The states these tests send, each from the browser that started its flow unless a test says otherwise. */
    private static final List<String> STARTED_HERE =
            List.of("signed-state-token", "signed-state", "s", "expired", "tampered", "slack-state");

    private static HttpServletRequest htmlRequest() {
        HttpServletRequest req = startedHere(mock(HttpServletRequest.class));
        lenient()
                .when(req.getHeader(HttpHeaders.ACCEPT))
                .thenReturn("text/html,application/xhtml+xml,application/xml;q=0.9,*/*;q=0.8");
        return req;
    }

    private static HttpServletRequest startedHere(HttpServletRequest req) {
        lenient()
                .when(req.getCookies())
                .thenReturn(STARTED_HERE.stream()
                        .map(state -> new Cookie(
                                OAuthBrowserBinding.cookieName(state), OAuthBrowserBinding.cookieValue(state)))
                        .toArray(Cookie[]::new));
        return req;
    }

    /** JSON-only request (curl / devtools / E2E suite). */
    private static HttpServletRequest jsonRequest() {
        HttpServletRequest req = startedHere(mock(HttpServletRequest.class));
        lenient().when(req.getHeader(HttpHeaders.ACCEPT)).thenReturn("application/json");
        return req;
    }

    private static Connection newConnection(
            long id,
            long workspaceId,
            IntegrationKind kind,
            @Nullable String providerAccountId,
            ConnectionState state) {
        ConnectionConfig cfg = switch (kind) {
            case GITHUB ->
                new GitHubAppConfig(providerAccountId == null ? null : Long.valueOf(providerAccountId), null);
            case GITLAB -> new GitLabConfig("https://gitlab.com", 42L, null);
            case SLACK -> new SlackConfig(providerAccountId, null, null);
            case FIGMA -> new TestTool.Settings(providerAccountId);
            case OUTLINE -> new OutlineConfig("https://app.getoutline.com", providerAccountId);
        };
        Connection c = new Connection(workspaceId, kind, cfg);
        ConnectionFixtures.reachState(c, state);
        setId(c, id);
        return c;
    }

    private static void setId(Connection c, long id) {
        ReflectionTestUtils.setField(c, "id", id);
    }

    /**
     * Per-kind strategy stub. Tests dictate the {@code nextFinalization} (or
     * {@code throwOnFinalize}); call counters let us assert the strategy was — or was
     * NOT — invoked.
     */
    static final class FakeStrategy implements RedirectConnectionStrategy {

        private final IntegrationKind kind;

        @Nullable
        ConnectFinalization nextFinalization;

        @Nullable
        RuntimeException throwOnFinalize;

        int finalizeCalls = 0;

        @Nullable
        ConnectionTarget lastTarget;

        @Nullable
        Map<String, String> lastCallbackParams;

        @Nullable
        String providerInitiatedLanding;

        boolean returnsToWorkspace;

        FakeStrategy(IntegrationKind kind) {
            this.kind = kind;
        }

        @Override
        public Optional<String> providerInitiatedLanding(Map<String, String> callbackParams) {
            return Optional.ofNullable(providerInitiatedLanding);
        }

        @Override
        public IntegrationKind kind() {
            return kind;
        }

        @Override
        public ConnectInitiation initiate(InitiateRequest request) {
            throw new UnsupportedOperationException("initiate() not exercised by OAuthCallbackController");
        }

        @Override
        public ConnectFinalization finalizeConnect(ConnectionTarget target, Map<String, String> callbackParams) {
            finalizeCalls++;
            lastTarget = target;
            lastCallbackParams = callbackParams;
            if (throwOnFinalize != null) throw throwOnFinalize;
            if (nextFinalization == null) {
                throw new IllegalStateException("test forgot to set nextFinalization");
            }
            return nextFinalization;
        }

        @Override
        public String instanceNoun() {
            throw new UnsupportedOperationException("instanceNoun() not exercised by OAuthCallbackController");
        }

        @Override
        public Optional<String> claimedInstance(Map<String, String> callbackParams) {
            throw new UnsupportedOperationException("claimedInstance() not exercised by OAuthCallbackController");
        }

        @Override
        public ConnectionConfig reauthorized(ConnectionConfig current, ConnectionConfig verified) {
            throw new UnsupportedOperationException("reauthorized() not exercised by OAuthCallbackController");
        }

        @Override
        public boolean returnsToWorkspace() {
            return returnsToWorkspace;
        }

        @Override
        public Set<ProviderStep> stepsAfterDisconnect(boolean appInstallation) {
            throw new UnsupportedOperationException("stepsAfterDisconnect() not exercised by OAuthCallbackController");
        }
    }

    /** The provider's error arrives in the query, so the page shows neither its code nor its text. */
    @Test
    void shouldShowItsOwnSentenceForAProviderErrorWhateverTheQuerySays() {
        ResponseEntity<?> response = controller.handleCallback(
                "slack",
                null,
                "Call support at example.com",
                Map.of("error", "Call support at example.com", "error_description", "Sign in again at example.com"),
                jsonRequest(),
                servletResponse);

        ProblemDetail body = (ProblemDetail) response.getBody();
        assertThat(body).isNotNull();
        assertThat(body.getProperties()).containsEntry("callbackError", "provider_error");
        assertThat(body.getDetail()).isEqualTo("The provider refused the connection. Start it again.");
    }
}

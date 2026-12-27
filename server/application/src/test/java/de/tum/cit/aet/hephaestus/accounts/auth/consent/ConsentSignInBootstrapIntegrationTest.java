package de.tum.cit.aet.hephaestus.accounts.auth.consent;

import static org.assertj.core.api.Assertions.assertThat;

import de.tum.cit.aet.hephaestus.accounts.auth.clientsession.InstalledClientKind;
import de.tum.cit.aet.hephaestus.accounts.auth.mcp.McpAuthorizationFlow;
import de.tum.cit.aet.hephaestus.accounts.auth.spi.HostSessions;
import de.tum.cit.aet.hephaestus.accounts.auth.web.AccountWebController;
import de.tum.cit.aet.hephaestus.platform.errors.ProblemType;
import de.tum.cit.aet.hephaestus.testconfig.RealAuthIntegrationTest;
import de.tum.cit.aet.hephaestus.testconfig.WorkspaceTestFixtures;
import de.tum.cit.aet.hephaestus.workspaces.Membership.WorkspaceRole;
import de.tum.cit.aet.hephaestus.workspaces.MembershipService;
import de.tum.cit.aet.hephaestus.workspaces.Workspace;
import de.tum.cit.aet.hephaestus.workspaces.WorkspaceRepository;
import de.tum.cit.aet.hephaestus.workspaces.project.HostSessionClient;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.Base64;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Import;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.TestPropertySource;
import org.springframework.test.web.reactive.server.WebTestClient;
import org.springframework.web.servlet.config.annotation.InterceptorRegistry;
import org.springframework.web.servlet.config.annotation.WebMvcConfigurer;
import org.springframework.web.util.UriComponentsBuilder;

/** The browser may carry another account's unfinished onboarding into an installed-client sign-in. */
// Sign-in on an instance without a study: the test profile names one.
@TestPropertySource(
        properties = {"hephaestus.auth.dev-login-enabled=true", "hephaestus.consent.research-organization="})
@Import(ConsentSignInBootstrapIntegrationTest.ConsentGateConfiguration.class)
class ConsentSignInBootstrapIntegrationTest extends RealAuthIntegrationTest {

    private static final String CLIENT_ID = "ijkajblcbajjpjbknfgdiiiljipafiko";
    private static final String CALLBACK = "https://" + CLIENT_ID + ".chromiumapp.org/callback";

    @Autowired
    private WebTestClient client;

    @Autowired
    private ConsentService consentService;

    @Autowired
    private HostSessions hostSessions;

    @Autowired
    private JdbcTemplate jdbc;

    @Autowired
    private WorkspaceRepository workspaces;

    @Autowired
    private MembershipService memberships;

    @Value("${hephaestus.auth.cookie-name:__Host-HEPHAESTUS_AT}")
    private String cookieName;

    @TestConfiguration(proxyBeanMethods = false)
    static class ConsentGateConfiguration {
        @Bean
        WebMvcConfigurer enableConsentGate(ConsentGateInterceptor interceptor) {
            // The test profile omits ConsentWebConfiguration; these cases need the real consent gate.
            return new WebMvcConfigurer() {
                @Override
                public void addInterceptors(InterceptorRegistry registry) {
                    registry.addInterceptor(interceptor);
                }
            };
        }
    }

    @Test
    void shouldSwitchInstalledClientAccountWhenBrowserAccountHasNotAcceptedNotice() throws Exception {
        String pendingCookie = signIn("pending-browser", null);
        assertProtectedContentBlocked(pendingCookie);

        client.get()
                .uri("/auth/client/configuration?clientId=" + CLIENT_ID)
                .cookie(cookieName, pendingCookie)
                .exchange()
                .expectStatus()
                .isOk()
                .expectBody()
                .jsonPath("$.registered")
                .isEqualTo(true);

        String verifier = "consent-regression-verifier-000000000000000000000000";
        String challenge = Base64.getUrlEncoder()
                .withoutPadding()
                .encodeToString(
                        MessageDigest.getInstance("SHA-256").digest(verifier.getBytes(StandardCharsets.US_ASCII)));
        URI callback = Objects.requireNonNull(client.get()
                .uri(builder -> builder.path("/auth/dev-login/client")
                        .queryParam("username", "installed-other-account")
                        .queryParam("client_id", CLIENT_ID)
                        .queryParam("redirect_uri", CALLBACK)
                        .queryParam("code_challenge", challenge)
                        .queryParam("code_challenge_method", "S256")
                        .queryParam("state", "consent-regression-state")
                        .build())
                .cookie(cookieName, pendingCookie)
                .exchange()
                .expectStatus()
                .is3xxRedirection()
                .returnResult(Void.class)
                .getResponseHeaders()
                .getLocation());
        assertThat(callback.getHost()).isEqualTo(CLIENT_ID + ".chromiumapp.org");
        assertThat(callback.getPath()).isEqualTo("/callback");
        var query = UriComponentsBuilder.fromUri(callback).build().getQueryParams();
        String code = Objects.requireNonNull(query.getFirst("code"));
        assertThat(query.getFirst("state")).isEqualTo("consent-regression-state");
        Map<?, ?> tokens = Objects.requireNonNull(client.post()
                .uri("/auth/client/token")
                .contentType(MediaType.APPLICATION_JSON)
                .bodyValue(
                        Map.of("clientId", CLIENT_ID, "redirectUri", CALLBACK, "code", code, "codeVerifier", verifier))
                .exchange()
                .expectStatus()
                .isOk()
                .expectBody(Map.class)
                .returnResult()
                .getResponseBody());
        String bearer = "Bearer " + Objects.requireNonNull(tokens.get("accessToken"));
        client.get()
                .uri("/user")
                .header(HttpHeaders.AUTHORIZATION, bearer)
                .exchange()
                .expectStatus()
                .isOk()
                .expectBody()
                .jsonPath("$.displayName")
                .isEqualTo("installed-other-account");
        // The gate answers before the operation, so the specification declares no such answer for it.
        client.mutate()
                .filters(List::clear)
                .build()
                .get()
                .uri("/workspaces")
                .header(HttpHeaders.AUTHORIZATION, bearer)
                .exchange()
                .expectStatus()
                .isEqualTo(428)
                .expectBody(Void.class);
        assertProtectedContentBlocked(pendingCookie);
    }

    @Test
    void shouldSwitchDevelopmentBrowserAccountWithoutAcceptingEitherAccountsNotice() {
        String pendingCookie = signIn("pending-first-account", null);
        String replacement = signIn("pending-second-account", pendingCookie);
        client.get()
                .uri("/user")
                .cookie(cookieName, replacement)
                .exchange()
                .expectStatus()
                .isOk()
                .expectBody()
                .jsonPath("$.displayName")
                .isEqualTo("pending-second-account");
        assertProtectedContentBlocked(pendingCookie);
        assertProtectedContentBlocked(replacement);
    }

    @Test
    void shouldReportTheAccountsConsentWithItsIdentity() {
        String session = signIn("identity-consent-account", null);
        var pending = currentUser(session);
        assertThat(pending.consent().completed()).isFalse();
        assertThat(pending.consent().noticeVersion()).isEqualTo(ConsentService.WORDING_VERSION);
        assertProtectedContentBlocked(session);

        String organization = pending.consent().researchOrganization();
        consentService.completeFirstLogin(
                pending.id(),
                new ConsentService.FirstLoginConsentDTO(
                        ConsentService.WORDING_VERSION, true, organization == null ? null : false, organization));

        assertThat(currentUser(session).consent().completed()).isTrue();
    }

    // ADR 0175 rule 12, case table G1 and G2: the notice gates an editor host's calls like the app's
    @Test
    void shouldGateAHostSessionOnTheNoticeExceptAtPairingRefreshAndLogout() {
        var host = new HostSessionClient(client, cookieName);
        Workspace course = WorkspaceTestFixtures.saveWithSettings(
                workspaces,
                jdbc,
                WorkspaceTestFixtures.activeWorkspace(
                        "host-" + UUID.randomUUID().toString().substring(0, 8)));
        jdbc.update("UPDATE workspace SET team_mentor_enabled = TRUE WHERE id = ?", course.getId());
        UUID team = UUID.randomUUID();
        jdbc.update(
                "INSERT INTO project_team(id, workspace_id, name, created_at) VALUES (?, ?, ?, now())",
                team,
                course.getId(),
                "Cup return");
        String teamRoute = "/workspaces/" + course.getWorkspaceSlug() + "/host/teams/" + team;
        var pending = hostSession(host, "host-pending", course, team, false);
        var completed = hostSession(host, "host-completed", course, team, true);

        host.get(completed.accessToken(), teamRoute).expectStatus().isOk().expectBody(Void.class);
        host.get(completed.accessToken(), "/host/teams").expectStatus().isOk().expectBody(Void.class);
        host.get(pending.accessToken(), teamRoute)
                .expectStatus()
                .isEqualTo(428)
                .expectBody()
                .jsonPath("$.type")
                .isEqualTo(ProblemType.NOTICE_REQUIRED.uri().toString());
        host.get(pending.accessToken(), "/host/teams")
                .expectStatus()
                .isEqualTo(428)
                .expectBody(Void.class);

        // Pairing, refresh and logout name no session of the account, so the notice does not gate them.
        host.create();
        var refreshed = Objects.requireNonNull(host.refresh(pending.refreshToken())
                .expectStatus()
                .isOk()
                .expectBody(HostSessionClient.PROBLEM)
                .returnResult()
                .getResponseBody());
        host.logout((String) Objects.requireNonNull(refreshed.get("refreshToken")))
                .expectStatus()
                .isNoContent()
                .expectBody(Void.class);
    }

    private HostSessions.Tokens hostSession(
            HostSessionClient host, String name, Workspace course, UUID team, boolean noticeCompleted) {
        String cookie = host.signIn(name);
        long account = McpAuthorizationFlow.accountId(cookie);
        memberships.createMembership(course, account, WorkspaceRole.MEMBER);
        jdbc.update(
                "INSERT INTO project_team_member(id, workspace_id, team_id, account_id, joined_at)"
                        + " VALUES (gen_random_uuid(), ?, ?, ?, now())",
                course.getId(),
                team,
                account);
        if (noticeCompleted) {
            String organization = consentService.status(account).researchOrganization();
            consentService.completeFirstLogin(
                    account,
                    new ConsentService.FirstLoginConsentDTO(
                            ConsentService.WORDING_VERSION, true, organization == null ? null : false, organization));
        }
        return hostSessions
                .open(account, InstalledClientKind.FIGMA_PLUGIN, name, null)
                .orElseThrow();
    }

    private AccountWebController.CurrentUserViewDTO currentUser(String cookie) {
        return Objects.requireNonNull(client.get()
                .uri("/user")
                .cookie(cookieName, cookie)
                .exchange()
                .expectStatus()
                .isOk()
                .expectBody(AccountWebController.CurrentUserViewDTO.class)
                .returnResult()
                .getResponseBody());
    }

    private String signIn(String username, @Nullable String ambientCookie) {
        var request = client.post().uri("/auth/dev-login").contentType(MediaType.APPLICATION_JSON);
        if (ambientCookie != null) request.cookie(cookieName, ambientCookie);
        var response = request.bodyValue(Map.of("username", username, "admin", false))
                .exchange()
                .expectStatus()
                .isNoContent()
                .returnResult(Void.class);
        return Objects.requireNonNull(response.getResponseCookies().getFirst(cookieName))
                .getValue();
    }

    private void assertProtectedContentBlocked(String cookie) {
        // The gate answers before the operation, so the specification declares no such answer for it.
        client.mutate()
                .filters(List::clear)
                .build()
                .get()
                .uri("/workspaces")
                .cookie(cookieName, cookie)
                .exchange()
                .expectStatus()
                .isEqualTo(428)
                .expectBody()
                .jsonPath("$.type")
                .isEqualTo(ProblemType.NOTICE_REQUIRED.uri().toString());
    }
}

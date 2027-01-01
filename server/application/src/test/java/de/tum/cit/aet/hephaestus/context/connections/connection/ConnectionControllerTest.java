package de.tum.cit.aet.hephaestus.context.connections.connection;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.isNull;
import static org.mockito.ArgumentMatchers.same;
import static org.mockito.Mockito.doReturn;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.spy;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import de.tum.cit.aet.hephaestus.accounts.identities.spi.IntegrationFamily;
import de.tum.cit.aet.hephaestus.accounts.identities.spi.IntegrationKind;
import de.tum.cit.aet.hephaestus.accounts.sessions.auth.AuthPropertiesFixture;
import de.tum.cit.aet.hephaestus.context.connections.TestTool;
import de.tum.cit.aet.hephaestus.context.connections.connection.ConnectionLifecycle.Cause;
import de.tum.cit.aet.hephaestus.context.connections.contract.RepositorySelection;
import de.tum.cit.aet.hephaestus.context.connections.integrations.ConnectionConfig;
import de.tum.cit.aet.hephaestus.context.connections.integrations.ConnectionStrategy;
import de.tum.cit.aet.hephaestus.context.connections.integrations.ConnectionStrategy.ConnectInitiation;
import de.tum.cit.aet.hephaestus.context.connections.integrations.CredentialBundle.BearerToken;
import de.tum.cit.aet.hephaestus.context.connections.integrations.DisconnectEffects.ProviderStep;
import de.tum.cit.aet.hephaestus.context.connections.integrations.SignedState;
import de.tum.cit.aet.hephaestus.context.connections.integrations.TokenCheck;
import de.tum.cit.aet.hephaestus.context.connections.integrations.TokenCheck.Answer;
import de.tum.cit.aet.hephaestus.context.connections.integrations.TokenCheck.Question;
import de.tum.cit.aet.hephaestus.context.integrations.github.connections.connection.ConnectGitHubRequestDTO;
import de.tum.cit.aet.hephaestus.context.integrations.github.connections.connection.GitHubAppConfig;
import de.tum.cit.aet.hephaestus.context.integrations.gitlab.connections.connection.GitLabConfig;
import de.tum.cit.aet.hephaestus.context.integrations.gitlab.connections.connection.ReconnectGitLabRequestDTO;
import de.tum.cit.aet.hephaestus.context.integrations.outline.connections.connection.ConnectOutlineRequestDTO;
import de.tum.cit.aet.hephaestus.context.integrations.outline.connections.connection.OutlineConfig;
import de.tum.cit.aet.hephaestus.context.integrations.slack.connections.SlackConfig;
import de.tum.cit.aet.hephaestus.context.integrations.slack.connections.connection.ConnectSlackRequestDTO;
import de.tum.cit.aet.hephaestus.organizations.workspaces.AccountType;
import de.tum.cit.aet.hephaestus.organizations.workspaces.Membership.WorkspaceRole;
import de.tum.cit.aet.hephaestus.organizations.workspaces.context.WorkspaceContext;
import de.tum.cit.aet.hephaestus.platform.security.PublicApiUrls;
import de.tum.cit.aet.hephaestus.testconfig.BaseUnitTest;
import jakarta.servlet.http.Cookie;
import java.net.URI;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Set;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.mockito.Mock;
import org.mockito.MockitoAnnotations;
import org.springframework.http.HttpStatus;
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.security.oauth2.server.resource.authentication.JwtAuthenticationToken;
import org.springframework.test.util.ReflectionTestUtils;
import org.springframework.web.server.ResponseStatusException;

class ConnectionControllerTest extends BaseUnitTest {

    @Mock
    private ConnectionAdminService admin;

    @Mock
    private TokenCheck outlineCheck;

    @Mock
    private TokenCheck gitlabCheck;

    private WorkspaceTokens sources;

    private FakeStrategy githubStrategy;
    private FakeStrategy gitlabStrategy;
    private ConnectionController controller;

    @AfterEach
    void clearAuthentication() {
        SecurityContextHolder.clearContext();
    }

    private static final OAuthBrowserBinding BROWSER_BINDING =
            new OAuthBrowserBinding(Clock.fixed(Instant.parse("2026-12-01T09:02:30Z"), ZoneOffset.UTC));

    private static final PublicApiUrls PUBLIC_URLS =
            new PublicApiUrls(AuthPropertiesFixture.withIssuer(URI.create("https://heph.example.test")));

    private final MockHttpServletResponse servletResponse = new MockHttpServletResponse();

    @BeforeEach
    void setUp() {
        var jwt = Jwt.withTokenValue("test").header("alg", "none").subject("42").build();
        SecurityContextHolder.getContext().setAuthentication(new JwtAuthenticationToken(jwt));
        MockitoAnnotations.openMocks(this);
        githubStrategy = new FakeStrategy(IntegrationKind.GITHUB);
        gitlabStrategy = new FakeStrategy(IntegrationKind.GITLAB);
        when(outlineCheck.kind()).thenReturn(IntegrationKind.OUTLINE);
        when(gitlabCheck.kind()).thenReturn(IntegrationKind.GITLAB);
        sources = spy(new WorkspaceTokens(
                List.of(), new TokenChecks(List.of(outlineCheck, gitlabCheck)), mock(ConnectionProvisioning.class)));
        controller = controller(githubStrategy, gitlabStrategy);
    }

    private ConnectionController controller(ConnectionStrategy... strategies) {
        return new ConnectionController(
                admin, new ConnectionStrategies(List.of(strategies)), sources, BROWSER_BINDING, PUBLIC_URLS);
    }

    @Test
    void shouldAnswerWithTheNextActionAndNoConnectionWhenAnAdminMustApproveAtTheProvider() {
        URI vendor = URI.create("https://github.com/apps/x/installations/new?state=abc");
        Instant expiry = Instant.parse("2026-12-01T09:10:00Z");
        githubStrategy.nextInitiation = new ConnectInitiation.RedirectToVendor(vendor, new SignedState("abc", expiry));

        var response = controller.createConnection(
                ctx(7L), new ConnectGitHubRequestDTO(ConnectGitHubRequestDTO.KIND, null, null), servletResponse);

        assertThat(response.getStatusCode().value()).isEqualTo(200);
        assertThat(response.getBody())
                .isEqualTo(new CreateConnectionResultDTO(
                        null, new ConnectionNextActionDTO(ConnectionNextActionDTO.Type.REDIRECT, vendor, expiry)));
        verify(admin, never()).createInlineConnection(anyLong(), any(), any(), anyLong());
        // The browser that starts the flow is the one whose callback may finish it.
        Cookie binding = servletResponse.getCookie(OAuthBrowserBinding.cookieName("abc"));
        assertNotNull(binding);
        assertThat(binding.getValue()).isEqualTo(OAuthBrowserBinding.cookieValue("abc"));
        assertThat(binding.getName()).startsWith("__Host-");
        assertThat(binding.isHttpOnly()).isTrue();
        assertThat(binding.getSecure()).isTrue();
        assertThat(binding.getPath()).isEqualTo("/");
        assertThat(binding.getMaxAge()).as("until the state expires").isEqualTo(450);
        assertThat(binding.getAttribute("SameSite")).isEqualTo("Lax");
    }

    @Test
    void shouldCheckTheChosenGroupAndProjectsBeforeAddingASource() {
        var request = new ReconnectGitLabRequestDTO(
                "GITLAB",
                "token",
                null,
                "team/group",
                42L,
                "https://gitlab.com",
                RepositorySelection.SELECTED,
                List.of(8L));
        var confirmed = mock(WorkspaceTokens.Confirmed.class);
        doReturn(confirmed)
                .when(sources)
                .confirmAdditional(new WorkspaceTokens.Request(
                        IntegrationKind.GITLAB, "team/group", 42L, "https://gitlab.com", "token", Set.of(8L)));
        var saved = newConnection(99L, 17L, IntegrationKind.GITLAB, ConnectionState.ACTIVE);
        when(admin.addSource(17L, IntegrationKind.GITLAB, confirmed, 42L))
                .thenReturn(new ConnectionAdminService.InlineConnection(saved, true));

        var response = controller.createConnection(ctx(17L), request, servletResponse);
        assertThat(response.getStatusCode().value()).isEqualTo(201);
        assertThat(response.getBody()).isEqualTo(new CreateConnectionResultDTO(ConnectionSummaryDTO.from(saved), null));
        verify(admin, never()).createInlineConnection(anyLong(), any(), any(), anyLong());
    }

    @Test
    void shouldAnswerOkWithTheConnectionWhenGitLabReconnects() {
        long workspaceId = 17L;
        var confirmed = new GitLabConfig("https://gitlab.com", 200L, null);
        var reconnect = new CheckedConnect.ReconnectSource(
                new BearerToken("glpat-fake", null), 99L, new TokenCheck.Account("group", AccountType.ORG), confirmed);
        var question = new Question("https://gitlab.com", "glpat-fake", "200", List.of());
        gitlabStrategy.nextInitiation =
                new ConnectInitiation.CheckDisconnected(List.of(new ConnectInitiation.Disconnected(99L, question)));
        when(gitlabCheck.check(question))
                .thenReturn(
                        new Answer.Confirmed(confirmed, new TokenCheck.Account("group", AccountType.ORG), List.of()));
        Connection saved = newConnection(99L, workspaceId, IntegrationKind.GITLAB, ConnectionState.ACTIVE);
        when(admin.createInlineConnection(workspaceId, IntegrationKind.GITLAB, reconnect, 42L))
                .thenReturn(new ConnectionAdminService.InlineConnection(saved, false));

        var response = controller.createConnection(
                ctx(workspaceId), ReconnectGitLabRequestDTO.reconnect("glpat-fake", 99L), servletResponse);

        assertThat(response.getStatusCode().value()).isEqualTo(200);
        assertThat(response.getHeaders().getLocation()).isNull();
        assertThat(response.getBody()).isEqualTo(new CreateConnectionResultDTO(ConnectionSummaryDTO.from(saved), null));
        assertThat(gitlabStrategy.lastRequest)
                .isEqualTo(new ConnectionStrategy.InitiateRequest(
                        workspaceId, IntegrationKind.GITLAB, null, "glpat-fake", 42L));
        // A pasted token returns to no callback, so nothing binds the browser.
        assertThat(servletResponse.getCookies()).isEmpty();
    }

    @Test
    void shouldAnswerCreatedWithTheAddressOfANewConnection() {
        var outline = new FakeStrategy(IntegrationKind.OUTLINE);
        var install = new CheckedConnect.Install(
                new BearerToken("ol-fake", null), new OutlineConfig("https://wiki.example.com", "team-1"));
        var question = new Question("https://wiki.example.com", "ol-fake", null, List.of());
        outline.nextInitiation = new ConnectInitiation.CheckToken(question);
        when(outlineCheck.check(question)).thenReturn(new Answer.Confirmed(install.config()));
        Connection saved = newConnection(99L, 17L, IntegrationKind.OUTLINE, ConnectionState.ACTIVE);
        when(admin.createInlineConnection(17L, IntegrationKind.OUTLINE, install, 42L))
                .thenReturn(new ConnectionAdminService.InlineConnection(saved, true));
        var workspace = ctx(17L);

        var response = controller(outline)
                .createConnection(
                        workspace,
                        new ConnectOutlineRequestDTO(
                                ConnectOutlineRequestDTO.KIND, "https://wiki.example.com", "ol-fake"),
                        servletResponse);

        assertThat(response.getStatusCode().value()).isEqualTo(201);
        assertThat(response.getHeaders().getLocation())
                .isEqualTo(
                        URI.create("https://heph.example.test/api/workspaces/" + workspace.slug() + "/connections/99"));
        assertThat(response.getBody()).isEqualTo(new CreateConnectionResultDTO(ConnectionSummaryDTO.from(saved), null));
        assertThat(outline.lastRequest)
                .isEqualTo(new ConnectionStrategy.InitiateRequest(
                        17L, IntegrationKind.OUTLINE, "https://wiki.example.com", "ol-fake", 42L));
    }

    @Test
    void shouldConnectNothingWhenTheCheckDoesNotConfirmTheToken() {
        var outline = new FakeStrategy(IntegrationKind.OUTLINE);
        var question = new Question("https://wiki.example.com", "ol-fake", null, List.of());
        outline.nextInitiation = new ConnectInitiation.CheckToken(question);
        var request =
                new ConnectOutlineRequestDTO(ConnectOutlineRequestDTO.KIND, "https://wiki.example.com", "ol-fake");
        when(outlineCheck.check(question))
                .thenReturn(new Answer.Refused("Outline does not accept this key."))
                .thenReturn(new Answer.Unanswered("Outline did not confirm this key"));

        assertThatThrownBy(() -> controller(outline).createConnection(ctx(17L), request, servletResponse))
                .isInstanceOfSatisfying(ResponseStatusException.class, refused -> {
                    assertThat(refused.getStatusCode()).isEqualTo(HttpStatus.UNPROCESSABLE_CONTENT);
                    assertThat(refused.getReason()).isEqualTo("Outline does not accept this key.");
                });
        assertThatThrownBy(() -> controller(outline).createConnection(ctx(17L), request, servletResponse))
                .isInstanceOfSatisfying(ResponseStatusException.class, refused -> {
                    assertThat(refused.getStatusCode()).isEqualTo(HttpStatus.BAD_GATEWAY);
                    assertThat(refused.getReason())
                            .isEqualTo("Outline did not confirm this key, so Hephaestus connected nothing."
                                    + " Try again in a moment.");
                });

        verify(admin, never()).createInlineConnection(anyLong(), any(), any(), anyLong());
    }

    @Test
    void shouldRefuseAKindThatThisInstanceCannotConnect() {
        assertThatThrownBy(() -> controller.createConnection(
                        ctx(1L), new ConnectSlackRequestDTO(ConnectSlackRequestDTO.KIND), servletResponse))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("This instance cannot connect that integration.");
    }

    @Test
    void shouldDisconnectThroughTheStrategyOfTheConnection() {
        Connection c = newConnection(7L, 42L, IntegrationKind.GITHUB, ConnectionState.ACTIVE);
        when(admin.findInWorkspaceOrThrow(42L, 7L)).thenReturn(c);

        var response = controller.disconnectConnection(
                ctx(42L), 7L, ConnectionSummaryDTO.from(c).etag());

        assertThat(response.getStatusCode()).isEqualTo(HttpStatus.NO_CONTENT);
        ArgumentCaptor<Cause> req = ArgumentCaptor.forClass(Cause.class);
        verify(admin).disconnect(same(c), anyLong(), req.capture(), same(githubStrategy), any());
        assertThat(req.getValue().eventType()).isEqualTo("DISCONNECT");
        assertThat(req.getValue().actorKind()).isEqualTo("ADMIN");
    }

    @Test
    void shouldDisconnectAStoredConnectionOfAWithdrawnTool() {
        var c = newConnection(7L, 42L, TestTool.KIND, ConnectionState.ACTIVE);
        when(admin.findInWorkspaceOrThrow(42L, 7L)).thenReturn(c);

        controller.disconnectConnection(
                ctx(42L), 7L, ConnectionSummaryDTO.from(c).etag());

        verify(admin).disconnect(same(c), anyLong(), any(), isNull(), any());
    }

    private static WorkspaceContext ctx(long workspaceId) {
        return new WorkspaceContext(
                workspaceId,
                "ws-" + workspaceId,
                "Workspace " + workspaceId,
                AccountType.ORG,
                null,
                Set.of(WorkspaceRole.ADMIN));
    }

    private Connection newConnection(long id, long workspaceId, IntegrationKind kind, ConnectionState state) {
        ConnectionConfig cfg = switch (kind.name()) {
            case "GITHUB" -> new GitHubAppConfig(100L, null);
            case "GITLAB" -> new GitLabConfig("https://gitlab.com", 200L, null);
            case "SLACK" -> new SlackConfig(null, null, null);
            case "SIXTH" -> new TestTool.Settings(null);
            case "OUTLINE" -> new OutlineConfig("https://app.getoutline.com", null);
            default -> throw new IllegalArgumentException("No fixture for " + kind);
        };
        Connection c = new Connection(workspaceId, kind, cfg);
        ConnectionFixtures.reachState(c, state);
        setIdAndTimestamps(c, id);
        return c;
    }

    private static void setIdAndTimestamps(Connection c, long id) {
        // The entity normally gets createdAt/updatedAt from @CreationTimestamp /
        // @UpdateTimestamp on save. Unit tests skip the JPA layer so we set them by
        // reflection — DTO serialisation would NPE on null Instants otherwise.
        ReflectionTestUtils.setField(c, "id", id);
        ReflectionTestUtils.setField(c, "createdAt", Instant.parse("2026-01-01T00:00:00Z"));
        ReflectionTestUtils.setField(c, "updatedAt", Instant.parse("2026-01-02T00:00:00Z"));
    }

    /** Per-kind strategy stub — initiate output is dictated by the test. */
    static final class FakeStrategy implements ConnectionStrategy {

        private final IntegrationKind kind;

        @Nullable
        ConnectInitiation nextInitiation;

        @Nullable
        InitiateRequest lastRequest;

        FakeStrategy(IntegrationKind kind) {
            this.kind = kind;
        }

        @Override
        public IntegrationKind kind() {
            return kind;
        }

        @Override
        public boolean reconnectsSource(boolean appInstallation) {
            return kind.family() == IntegrationFamily.SCM;
        }

        @Override
        public ConnectInitiation initiate(InitiateRequest request) {
            lastRequest = request;
            if (nextInitiation == null) {
                throw new IllegalStateException("test forgot to set nextInitiation for " + kind);
            }
            return nextInitiation;
        }

        @Override
        public Set<ProviderStep> stepsAfterDisconnect(boolean appInstallation) {
            return appInstallation ? Set.of() : Set.of(ProviderStep.REVOKE_ACCESS_TOKEN);
        }
    }
}

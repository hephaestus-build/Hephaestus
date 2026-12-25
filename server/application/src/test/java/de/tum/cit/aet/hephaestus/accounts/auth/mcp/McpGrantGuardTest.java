package de.tum.cit.aet.hephaestus.accounts.auth.mcp;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import de.tum.cit.aet.hephaestus.accounts.auth.spi.McpWorkspaceDirectory;
import de.tum.cit.aet.hephaestus.accounts.auth.spi.McpWorkspaceDirectory.McpWorkspace;
import de.tum.cit.aet.hephaestus.accounts.mcp.McpScope;
import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpStatus;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.security.authentication.InsufficientAuthenticationException;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.security.oauth2.server.resource.InvalidBearerTokenException;
import org.springframework.security.oauth2.server.resource.authentication.JwtAuthenticationToken;
import org.springframework.web.context.request.RequestContextHolder;
import org.springframework.web.context.request.ServletRequestAttributes;
import org.springframework.web.servlet.function.RouterFunctions;
import org.springframework.web.servlet.function.ServerRequest;
import org.springframework.web.servlet.function.ServerResponse;

/**
 * Each refused request of a workspace MCP endpoint counts once, by its reason. The registry belongs to the test: in a
 * running application every client counts on the same meters.
 */
@Tag("unit")
class McpGrantGuardTest {

    private static final String SLUG = "course";
    private static final String RESOURCE = "https://hephaestus.example/api/workspaces/course/mcp";
    private static final long WORKSPACE = 7;
    private static final long ACCOUNT = 11;
    private static final UUID SESSION = UUID.randomUUID();
    private static final UUID GRANT = UUID.randomUUID();

    private final McpClientGrantRepository grants = mock(McpClientGrantRepository.class);
    private final McpWorkspaceDirectory workspaces = mock(McpWorkspaceDirectory.class);
    private final McpResources resources = mock(McpResources.class);
    private final SimpleMeterRegistry registry = new SimpleMeterRegistry();
    private final McpGrantGuard guard = new McpGrantGuard(grants, workspaces, resources, registry);
    private final MockHttpServletRequest request = new MockHttpServletRequest();

    @BeforeEach
    void callTheEndpointWithAToken() {
        when(resources.resourceFor(SLUG)).thenReturn(RESOURCE);
        when(resources.resourceMetadataFor(SLUG)).thenReturn("https://hephaestus.example/metadata");
        when(workspaces.findActiveBySlug(SLUG))
                .thenReturn(Optional.of(new McpWorkspace(WORKSPACE, SLUG, "Course", false)));
        request.setAttribute(RouterFunctions.URI_TEMPLATE_VARIABLES_ATTRIBUTE, Map.of("workspaceSlug", SLUG));
        RequestContextHolder.setRequestAttributes(new ServletRequestAttributes(request));
        var token = Jwt.withTokenValue("token")
                .header("alg", "none")
                .audience(List.of(RESOURCE))
                .claim("sid", SESSION.toString())
                .build();
        SecurityContextHolder.getContext().setAuthentication(new JwtAuthenticationToken(token));
    }

    @AfterEach
    void clearTheRequest() {
        SecurityContextHolder.clearContext();
        RequestContextHolder.resetRequestAttributes();
    }

    @Test
    void shouldCountOneInvalidTokenWhenTheGrantEndsDuringTheCall() throws Exception {
        when(grants.findActiveBySession(SESSION))
                .thenReturn(Optional.of(grant("practices:write")))
                .thenReturn(Optional.empty());

        assertThat(callAToolThatChecksAgain().statusCode()).isEqualTo(HttpStatus.UNAUTHORIZED);

        assertRefusals(0, 1, 0);
    }

    @Test
    void shouldCountOneMissingScopeWhenOnlyReadRemainsDuringTheCall() throws Exception {
        when(grants.findActiveBySession(SESSION))
                .thenReturn(Optional.of(grant("practices:write")))
                .thenReturn(Optional.of(grant("practices:read")));

        assertThat(callAToolThatChecksAgain().statusCode()).isEqualTo(HttpStatus.FORBIDDEN);

        assertRefusals(0, 0, 1);
    }

    /** The tool answers a lost role itself: the client needs no other token, so it gets no challenge. */
    @Test
    void shouldCountNoRefusalWhenTheRoleEndsDuringTheCall() throws Exception {
        when(grants.findActiveBySession(SESSION)).thenReturn(Optional.of(grant("practices:write")));

        assertThat(callAToolThatChecksAgain().statusCode()).isEqualTo(HttpStatus.OK);

        assertRefusals(0, 0, 0);
    }

    @Test
    void shouldCountAMissingScopeWhenAWriteToolIsRefusedBeforeItRuns() {
        assertThat(guard.insufficientScope(SLUG, McpScope.PRACTICES_WRITE).statusCode())
                .isEqualTo(HttpStatus.FORBIDDEN);

        assertRefusals(0, 0, 1);
    }

    @Test
    void shouldCountARequestWithoutATokenApartFromAnUnknownToken() {
        var challenges = new McpChallenges(resources, registry);

        challenges.commence(
                request, new MockHttpServletResponse(), new InsufficientAuthenticationException("No token"));
        assertRefusals(1, 0, 0);

        challenges.commence(request, new MockHttpServletResponse(), new InvalidBearerTokenException("Unknown token"));
        assertRefusals(1, 1, 0);
    }

    private ServerResponse callAToolThatChecksAgain() throws Exception {
        return guard.filter(ServerRequest.create(request, List.of()), admitted -> {
            assertThatThrownBy(() -> guard.requireCurrentAdmin(WORKSPACE, SLUG, ACCOUNT))
                    .isInstanceOf(AccessDeniedException.class);
            return ServerResponse.ok().build();
        });
    }

    private void assertRefusals(double missingToken, double invalidToken, double insufficientScope) {
        assertThat(refusals("missing_token")).as("missing_token").isEqualTo(missingToken);
        assertThat(refusals("invalid_token")).as("invalid_token").isEqualTo(invalidToken);
        assertThat(refusals("insufficient_scope")).as("insufficient_scope").isEqualTo(insufficientScope);
    }

    private double refusals(String reason) {
        return registry.get("mcp.auth.refusals").tag("reason", reason).counter().count();
    }

    private static McpClientGrant grant(String scopes) {
        var grant = new McpClientGrant(
                GRANT,
                WORKSPACE,
                ACCOUNT,
                "https://client.example/metadata.json",
                "Client",
                "http://127.0.0.1/callback",
                RESOURCE,
                scopes,
                "challenge",
                null,
                Instant.now());
        grant.activate(SESSION, Instant.now());
        return grant;
    }
}

package de.tum.cit.aet.hephaestus.organizations.workspaces;

import static org.assertj.core.api.Assertions.assertThat;

import de.tum.cit.aet.hephaestus.accounts.account.access.RequireOrganizationAdmin;
import de.tum.cit.aet.hephaestus.accounts.account.principal.InstalledClientKind;
import de.tum.cit.aet.hephaestus.accounts.signin.audit.AuthEventRepository;
import de.tum.cit.aet.hephaestus.accounts.signin.jwt.JwtSigningKeyService;
import de.tum.cit.aet.hephaestus.accounts.signin.spi.HostSessions;
import de.tum.cit.aet.hephaestus.platform.audit.auth.AuthEvent;
import de.tum.cit.aet.hephaestus.platform.web.ApiPath;
import de.tum.cit.aet.hephaestus.platform.web.RequestReference;
import de.tum.cit.aet.hephaestus.testconfig.FixtureSql;
import de.tum.cit.aet.hephaestus.testconfig.TestAuthUtils;
import de.tum.cit.aet.hephaestus.testconfig.WorkspaceEchoControllers.PersonalEcho;
import de.tum.cit.aet.hephaestus.testconfig.WorkspaceEchoControllers.WorkspaceContextSnapshot;
import de.tum.cit.aet.hephaestus.testconfig.WorkspaceTestFixtures;
import java.time.Instant;
import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.TreeMap;
import java.util.UUID;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.core.ParameterizedTypeReference;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpMethod;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.security.web.SecurityFilterChain;
import org.springframework.test.web.reactive.server.WebTestClient;
import org.springframework.web.bind.annotation.RequestMethod;
import org.springframework.web.servlet.mvc.method.annotation.RequestMappingHandlerMapping;

/**
 * A personal space admits only its owner (KR-06): an instance admin gets the answer for a workspace that does not exist
 * on every annotation-mapped API route whose path names {@code {workspaceSlug}}, and no elevation is recorded. A route
 * of the editor-host chain takes an editor's own sign-in instead of the admin's, so it has its own two cases. The MCP
 * router function and routes that take a workspace another way are covered by the lookups they use
 * ({@code PersonalSpaceIntegrationTest}).
 */
class PersonalSpaceElevationRefusalTest extends AbstractWorkspaceIntegrationTest {
    @Autowired
    private WebTestClient webTestClient;

    @Autowired
    @FixtureSql.Rows
    private JdbcTemplate jdbc;

    @Autowired
    @FixtureSql.Rows
    private JdbcTemplate fixtureRows;

    @Autowired
    private WorkspaceRepository workspaces;

    @Autowired
    private AuthEventRepository authEvents;

    @Autowired
    @Qualifier("requestMappingHandlerMapping")
    private RequestMappingHandlerMapping handlerMapping;

    @Autowired
    @Qualifier("hostSecurityFilterChain")
    private SecurityFilterChain hostChain;

    @Autowired
    private HostSessions hostSessions;

    @Autowired
    private JwtSigningKeyService signingKeys;

    /** Stands for each path variable of an editor-host route until the test fills it. */
    private static final String ID = "{id}";

    private long ownerId;
    private long adminId;
    private String slug;

    @BeforeEach
    void provision() {
        ownerId = Objects.requireNonNull(persistAccount("Personal owner").getId());
        adminId = Objects.requireNonNull(persistInstanceAdmin("Instance admin").getId());
        long spaceId = PersonalSpaceFixtures.insert(jdbc, ownerId);
        slug = Objects.requireNonNull(
                fixtureRows.queryForObject("SELECT slug FROM workspace WHERE id = ?", String.class, spaceId));
    }

    @Test
    void shouldHideAnotherPersonsPersonalSpaceFromAdministratorsOnEveryMappedSlugRoute() {
        String csrf = TestAuthUtils.fetchCsrfToken(webTestClient);
        String instance = "mock-jwt-verified-admin-" + adminId;
        String organization = "mock-jwt-organization-admin-"
                + persistAccount("Organization admin").getId();
        var answered = new ArrayList<String>();
        for (var route : workspaceRoutes()) {
            if (ofEditorHost(route)) {
                continue;
            }
            int status = statusForAdmin(route, slug, csrf, instance);
            if (route.organizationAdmin()) {
                // A role refusal alone never exercises the workspace lookup.
                assertThat(status).as("%s", route).isEqualTo(403);
                assertThat(statusForAdmin(route, "no-such-workspace", csrf, instance))
                        .as("%s", route)
                        .isEqualTo(403);
                assertThat(statusForAdmin(route, "no-such-workspace", csrf, organization))
                        .as("%s", route)
                        .isEqualTo(404);
                status = statusForAdmin(route, slug, csrf, organization);
            }
            if (status != 404) {
                answered.add(route.method() + " " + route.path() + " -> " + status);
            }
        }

        assertThat(answered)
                .as("routes of a personal space that an administrator reached")
                .isEmpty();
        assertNoElevation();
    }

    private int statusForAdmin(Route route, String workspaceSlug, String csrf, String token) {
        var request = webTestClient
                .method(route.method())
                .uri(route.path().replace("{workspaceSlug}", workspaceSlug))
                .headers(headers -> headers.setBearerAuth(token))
                .headers(TestAuthUtils.withCsrf(csrf));
        // A body, so that a route outside /workspaces reaches its workspace lookup rather than refusing the input.
        var exchange = HttpMethod.GET.equals(route.method()) || HttpMethod.DELETE.equals(route.method())
                ? request.exchange()
                : request.contentType(MediaType.APPLICATION_JSON)
                        .bodyValue("{}")
                        .exchange();
        return exchange.expectBody(Void.class).returnResult().getStatus().value();
    }

    /** The chain refuses before it looks at the path, so the answer tells nothing about the workspace that it names. */
    @Test
    void shouldAnswerTheSameOnEveryEditorHostRouteWithoutAnEditorSignInWhateverTheSlugNames() {
        Workspace team = workspaces.save(WorkspaceTestFixtures.activeWorkspace("team-next-door"));
        grantEmergencyAccess(team, adminId);
        join(team, adminId);
        UUID id = UUID.randomUUID();

        for (var route : editorHostRoutes()) {
            for (String token : new String[] {null, "mock-jwt-verified-admin-" + adminId, "not-an-editor-token"}) {
                Answer unknown = hostAnswer(route, "no-such-workspace", id, token);
                assertThat(unknown.status())
                        .as("%s with token %s", route, token)
                        .isEqualTo(401);
                assertThat(hostAnswer(route, slug, id, token))
                        .as("%s of a personal space with token %s", route, token)
                        .isEqualTo(unknown);
                assertThat(hostAnswer(route, team.getWorkspaceSlug(), id, token))
                        .as("%s of a team workspace with token %s", route, token)
                        .isEqualTo(unknown);
            }
        }
        assertNoElevation();
    }

    /** The admin's own workspace makes the sign-in valid, so only the personal space's slug is refused. */
    @Test
    void shouldAnswerLikeAnUnknownWorkspaceToAnInstanceAdminsEditorOnEveryEditorHostRouteOfAPersonalSpace() {
        Workspace team = workspaces.save(WorkspaceTestFixtures.activeWorkspace("team-next-door"));
        grantEmergencyAccess(team, adminId);
        join(team, adminId);
        UUID id = UUID.randomUUID();
        // The database is cleaned before each test, and an editor session is signed with a key of this instance.
        signingKeys.ensureActiveKey();
        String token = hostSessions
                .open(adminId, InstalledClientKind.FIGMA_PLUGIN, "Admin's Figma", null)
                .orElseThrow()
                .accessToken();

        // The control: the admin's editor reads the admin's own workspace.
        webTestClient
                .get()
                .uri("/workspaces/{slug}/host/practices", team.getWorkspaceSlug())
                .headers(headers -> headers.setBearerAuth(token))
                .exchange()
                .expectStatus()
                .isOk()
                .expectBody(Void.class);
        for (var route : editorHostRoutes()) {
            Answer unknown = hostAnswer(route, "no-such-workspace", id, token);
            assertThat(unknown.status()).as("%s", route).isEqualTo(404);
            assertThat(hostAnswer(route, slug, id, token))
                    .as("%s of a personal space", route)
                    .isEqualTo(unknown);
        }
        assertNoElevation();
    }

    /** The same admin is still elevated in a team workspace, so the refusal above is the personal space's. */
    @Test
    void shouldStillElevateTheInstanceAdminInATeamWorkspace() {
        Workspace team = workspaces.save(WorkspaceTestFixtures.activeWorkspace("team-next-door"));
        grantEmergencyAccess(team, adminId);

        var snapshot = webTestClient
                .get()
                .uri("/workspaces/{slug}/context-echo", emergencyAddress(team))
                .headers(headers -> headers.setBearerAuth("mock-jwt-verified-admin-" + adminId))
                .exchange()
                .expectStatus()
                .isOk()
                .expectBody(WorkspaceContextSnapshot.class)
                .returnResult()
                .getResponseBody();

        assertThat(snapshot).isNotNull();
        assertThat(snapshot.roles()).containsExactly("ADMIN");
    }

    @Test
    void shouldLetTheOwnerIntoARouteThatAllowsAPersonalSpaceAndNoOther() {
        var echo = webTestClient
                .get()
                .uri("/workspaces/{slug}/personal-test/echo", slug)
                .headers(headers -> headers.setBearerAuth("mock-jwt-member-" + ownerId))
                .exchange()
                .expectStatus()
                .isOk()
                .expectBody(PersonalEcho.class)
                .returnResult()
                .getResponseBody();
        assertThat(echo).isEqualTo(new PersonalEcho("PERSONAL", List.of("MEMBER")));

        webTestClient
                .get()
                .uri("/workspaces/{slug}/scoped-test/echo", slug)
                .headers(headers -> headers.setBearerAuth("mock-jwt-member-" + ownerId))
                .exchange()
                .expectStatus()
                .isNotFound()
                .expectBody(Void.class);
    }

    @Test
    void shouldAnswerNotFoundToAnotherSignedInPerson() {
        long otherId = Objects.requireNonNull(persistAccount("Someone else").getId());

        webTestClient
                .get()
                .uri("/workspaces/{slug}/personal-test/echo", slug)
                .headers(headers -> headers.setBearerAuth("mock-jwt-member-" + otherId))
                .exchange()
                .expectStatus()
                .isNotFound()
                .expectBody(Void.class);
    }

    private void assertNoElevation() {
        assertThat(authEvents.findByAccountSince(adminId, Instant.EPOCH))
                .noneMatch(event -> event.getEventType() == AuthEvent.EventType.WORKSPACE_ELEVATION);
    }

    private void join(Workspace workspace, long accountId) {
        workspaceMembershipService.createMembership(workspace, accountId, Membership.WorkspaceRole.MEMBER);
    }

    /** All that a host can see of an answer, without the members that name the one request. */
    private record Answer(int status, Map<String, List<String>> headers, Map<String, Object> body) {}

    private Answer hostAnswer(Route route, String workspaceSlug, UUID id, @Nullable String token) {
        var request = webTestClient
                .method(route.method())
                .uri(route.path().replace("{workspaceSlug}", workspaceSlug).replace(ID, id.toString()))
                .headers(headers -> {
                    if (token != null) {
                        headers.setBearerAuth(token);
                    }
                });
        var result = (HttpMethod.GET.equals(route.method()) || HttpMethod.DELETE.equals(route.method())
                        ? request.exchange()
                        : request.contentType(MediaType.APPLICATION_JSON)
                                .bodyValue("{}")
                                .exchange())
                .expectBody(new ParameterizedTypeReference<Map<String, Object>>() {})
                .returnResult();
        var headers = new TreeMap<String, List<String>>(String.CASE_INSENSITIVE_ORDER);
        result.getResponseHeaders().forEach(headers::put);
        headers.remove(HttpHeaders.DATE);
        headers.remove(RequestReference.HEADER);
        // Tomcat closes a connection after server.tomcat.max-keep-alive-requests requests and puts "Connection: close"
        // on the last answer. Which answer that is depends on the requests of the tests that ran before.
        headers.remove(HttpHeaders.CONNECTION);
        var body = new TreeMap<>(Objects.requireNonNull(result.getResponseBody()));
        body.remove(RequestReference.PROPERTY);
        return new Answer(result.getStatus().value(), headers, body);
    }

    private record Route(HttpMethod method, String path, boolean organizationAdmin) {}

    /** Asks the chain itself, so a new route of an editor host needs no entry here. */
    private boolean ofEditorHost(Route route) {
        return hostChain.matches(new MockHttpServletRequest(
                route.method().name(), ApiPath.of(route.path().replace("{workspaceSlug}", slug))));
    }

    private List<Route> editorHostRoutes() {
        var routes = workspaceRoutes().stream()
                .filter(this::ofEditorHost)
                .map(route -> new Route(
                        route.method(), route.path().replaceAll("/1(?=/|$)", "/" + ID), route.organizationAdmin()))
                .toList();
        assertThat(routes).as("editor-host routes of a workspace").isNotEmpty();
        return routes;
    }

    /**
     * Every annotation-mapped handler route that names a workspace slug, under {@code /workspaces} or elsewhere, such as
     * an instance admin route, with each other path variable filled in. Router functions are not in this mapping.
     */
    private Set<Route> workspaceRoutes() {
        var routes = new LinkedHashSet<Route>();
        handlerMapping.getHandlerMethods().forEach((info, handler) -> {
            boolean organizationAdmin = handler.getBeanType().isAnnotationPresent(RequireOrganizationAdmin.class)
                    || handler.hasMethodAnnotation(RequireOrganizationAdmin.class);
            var patterns = info.getPathPatternsCondition();
            if (patterns == null) {
                return;
            }
            Set<RequestMethod> methods = info.getMethodsCondition().getMethods();
            for (String pattern : patterns.getPatternValues()) {
                if (!pattern.startsWith(ApiPath.PREFIX) || !pattern.contains("{workspaceSlug}")) {
                    continue;
                }
                String path = pattern.substring(ApiPath.PREFIX.length())
                        .replaceAll("\\{(?!workspaceSlug})[^}]*}", "1")
                        .replace("**", "x");
                if (methods.isEmpty()) {
                    routes.add(new Route(HttpMethod.GET, path, organizationAdmin));
                }
                methods.stream()
                        .filter(method -> method != RequestMethod.OPTIONS)
                        .forEach(method ->
                                routes.add(new Route(HttpMethod.valueOf(method.name()), path, organizationAdmin)));
            }
        });
        assertThat(routes).as("workspace routes").hasSizeGreaterThan(50);
        return routes;
    }
}

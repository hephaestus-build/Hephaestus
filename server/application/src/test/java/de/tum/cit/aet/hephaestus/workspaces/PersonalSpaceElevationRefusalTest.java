package de.tum.cit.aet.hephaestus.workspaces;

import static org.assertj.core.api.Assertions.assertThat;

import de.tum.cit.aet.hephaestus.accounts.auth.audit.AuthEvent;
import de.tum.cit.aet.hephaestus.accounts.auth.audit.AuthEventRepository;
import de.tum.cit.aet.hephaestus.accounts.auth.clientsession.InstalledClientKind;
import de.tum.cit.aet.hephaestus.accounts.auth.jwt.JwtSigningKeyService;
import de.tum.cit.aet.hephaestus.accounts.auth.spi.HostSessions;
import de.tum.cit.aet.hephaestus.platform.web.ApiPath;
import de.tum.cit.aet.hephaestus.platform.web.RequestReference;
import de.tum.cit.aet.hephaestus.testconfig.TestAuthUtils;
import de.tum.cit.aet.hephaestus.testconfig.Unique;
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
    private JdbcTemplate jdbc;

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

    /** Stands for each path variable of an editor-host route until the team is known. */
    private static final String TEAM_ID = "{teamId}";

    private long ownerId;
    private long adminId;
    private String slug;

    @BeforeEach
    void provision() {
        ownerId = Objects.requireNonNull(persistAccount("Personal owner").getId());
        adminId = Objects.requireNonNull(persistInstanceAdmin("Instance admin").getId());
        long spaceId = PersonalSpaceFixtures.insert(jdbc, ownerId);
        slug = Objects.requireNonNull(
                jdbc.queryForObject("SELECT slug FROM workspace WHERE id = ?", String.class, spaceId));
    }

    @Test
    void shouldAnswerNotFoundToAnInstanceAdminOnEveryMappedSlugRouteOfAnotherPersonsPersonalSpace() {
        String csrf = TestAuthUtils.fetchCsrfToken(webTestClient);
        var answered = new ArrayList<String>();
        for (var route : workspaceRoutes()) {
            if (ofEditorHost(route)) {
                continue;
            }
            var request = webTestClient
                    .method(route.method())
                    .uri(route.path().replace("{workspaceSlug}", slug))
                    .headers(headers -> headers.setBearerAuth("mock-jwt-admin-" + adminId))
                    .headers(TestAuthUtils.withCsrf(csrf));
            // A body, so that a route outside /workspaces reaches its workspace lookup rather than refusing the input.
            var exchange = HttpMethod.GET.equals(route.method()) || HttpMethod.DELETE.equals(route.method())
                    ? request.exchange()
                    : request.contentType(MediaType.APPLICATION_JSON)
                            .bodyValue("{}")
                            .exchange();
            int status =
                    exchange.expectBody(Void.class).returnResult().getStatus().value();
            if (status != 404) {
                answered.add(route.method() + " " + route.path() + " -> " + status);
            }
        }

        assertThat(answered)
                .as("routes of a personal space that an instance admin reached")
                .isEmpty();
        assertNoElevation();
    }

    /** The chain refuses before it looks at the path, so the answer tells nothing about the workspace that it names. */
    @Test
    void shouldAnswerTheSameOnEveryEditorHostRouteWithoutAnEditorSignInWhateverTheSlugNames() {
        Workspace team = workspaces.save(WorkspaceTestFixtures.activeWorkspace(Unique.slug("team-next-door")));
        UUID teamId = projectTeamOf(team, adminId);

        for (var route : editorHostRoutes()) {
            for (String token : new String[] {null, "mock-jwt-admin-" + adminId, "not-an-editor-token"}) {
                Answer unknown = hostAnswer(route, "no-such-workspace", teamId, token);
                assertThat(unknown.status())
                        .as("%s with token %s", route, token)
                        .isEqualTo(401);
                assertThat(hostAnswer(route, slug, teamId, token))
                        .as("%s of a personal space with token %s", route, token)
                        .isEqualTo(unknown);
                assertThat(hostAnswer(route, team.getWorkspaceSlug(), teamId, token))
                        .as("%s of a team workspace with token %s", route, token)
                        .isEqualTo(unknown);
            }
        }
        assertNoElevation();
    }

    /** The admin's own team makes the sign-in and the team id valid, so only the personal space's slug is refused. */
    @Test
    void shouldAnswerLikeAnUnknownWorkspaceToAnInstanceAdminsEditorOnEveryEditorHostRouteOfAPersonalSpace() {
        Workspace team = workspaces.save(WorkspaceTestFixtures.activeWorkspace(Unique.slug("team-next-door")));
        UUID teamId = projectTeamOf(team, adminId);
        // A class that runs alone empties the database, and an editor session is signed with a key of this instance.
        signingKeys.ensureActiveKey();
        String token = hostSessions
                .open(adminId, InstalledClientKind.FIGMA_PLUGIN, "Admin's Figma", null)
                .orElseThrow()
                .accessToken();

        assertThat(hostAnswer(
                                new Route(HttpMethod.GET, "/workspaces/{workspaceSlug}/host/teams/" + TEAM_ID),
                                team.getWorkspaceSlug(),
                                teamId,
                                token)
                        .status())
                .as("the admin's editor reads the admin's own team")
                .isEqualTo(200);
        for (var route : editorHostRoutes()) {
            Answer unknown = hostAnswer(route, "no-such-workspace", teamId, token);
            assertThat(unknown.status()).as("%s", route).isEqualTo(404);
            assertThat(hostAnswer(route, slug, teamId, token))
                    .as("%s of a personal space", route)
                    .isEqualTo(unknown);
        }
        assertNoElevation();
    }

    /** The same admin is still elevated in a team workspace, so the refusal above is the personal space's. */
    @Test
    void shouldStillElevateTheInstanceAdminInATeamWorkspace() {
        Workspace team = workspaces.save(WorkspaceTestFixtures.activeWorkspace(Unique.slug("team-next-door")));

        var snapshot = webTestClient
                .get()
                .uri("/workspaces/{slug}/context-echo", team.getWorkspaceSlug())
                .headers(headers -> headers.setBearerAuth("mock-jwt-admin-" + adminId))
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

    /** A standing team of the workspace, which has team mentoring on, with the account as its member. */
    private UUID projectTeamOf(Workspace workspace, long accountId) {
        workspaceMembershipService.createMembership(workspace, accountId, Membership.WorkspaceRole.MEMBER);
        jdbc.update("UPDATE workspace SET team_mentor_enabled = true WHERE id = ?", workspace.getId());
        UUID teamId = UUID.randomUUID();
        jdbc.update(
                "INSERT INTO project_team(id, workspace_id, name, created_at) VALUES (?, ?, 'Refill', now())",
                teamId,
                workspace.getId());
        jdbc.update(
                "INSERT INTO project_team_member(id, workspace_id, team_id, account_id, joined_at)"
                        + " VALUES (gen_random_uuid(), ?, ?, ?, now())",
                workspace.getId(),
                teamId,
                accountId);
        return teamId;
    }

    /** All that a host can see of an answer, without the members that name the one request. */
    private record Answer(int status, Map<String, List<String>> headers, Map<String, Object> body) {}

    private Answer hostAnswer(Route route, String workspaceSlug, UUID teamId, @Nullable String token) {
        var request = webTestClient
                .method(route.method())
                .uri(route.path().replace("{workspaceSlug}", workspaceSlug).replace(TEAM_ID, teamId.toString()))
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

    private record Route(HttpMethod method, String path) {}

    /** Asks the chain itself, so a new route of an editor host needs no entry here. */
    private boolean ofEditorHost(Route route) {
        return hostChain.matches(new MockHttpServletRequest(
                route.method().name(), ApiPath.of(route.path().replace("{workspaceSlug}", slug))));
    }

    private List<Route> editorHostRoutes() {
        var routes = workspaceRoutes().stream()
                .filter(this::ofEditorHost)
                .map(route -> new Route(route.method(), route.path().replaceAll("/1(?=/|$)", "/{teamId}")))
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
        handlerMapping.getHandlerMethods().keySet().forEach(info -> {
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
                    routes.add(new Route(HttpMethod.GET, path));
                }
                methods.stream()
                        .filter(method -> method != RequestMethod.OPTIONS)
                        .forEach(method -> routes.add(new Route(HttpMethod.valueOf(method.name()), path)));
            }
        });
        assertThat(routes).as("workspace routes").hasSizeGreaterThan(50);
        return routes;
    }
}

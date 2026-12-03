package de.tum.cit.aet.hephaestus.workspace.context;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.lenient;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import de.tum.cit.aet.hephaestus.core.auth.spi.AdminPasskeyAccess;
import de.tum.cit.aet.hephaestus.core.auth.spi.ConsentGate;
import de.tum.cit.aet.hephaestus.core.auth.spi.WorkspaceElevationAudit;
import de.tum.cit.aet.hephaestus.core.security.SecurityUtils;
import de.tum.cit.aet.hephaestus.core.web.ApiPath;
import de.tum.cit.aet.hephaestus.testconfig.BaseUnitTest;
import de.tum.cit.aet.hephaestus.workspace.AccountType;
import de.tum.cit.aet.hephaestus.workspace.CurrentAccountUsers;
import de.tum.cit.aet.hephaestus.workspace.MembershipRepository;
import de.tum.cit.aet.hephaestus.workspace.Workspace;
import de.tum.cit.aet.hephaestus.workspace.WorkspaceActorSelector;
import de.tum.cit.aet.hephaestus.workspace.WorkspaceKind;
import de.tum.cit.aet.hephaestus.workspace.WorkspaceRepository;
import de.tum.cit.aet.hephaestus.workspace.WorkspaceSlugHistoryRepository;
import de.tum.cit.aet.hephaestus.workspace.validation.WorkspaceSlugValidator;
import jakarta.servlet.FilterChain;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.stream.Stream;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.MethodSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.support.StaticListableBeanFactory;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.security.oauth2.server.resource.authentication.JwtAuthenticationToken;
import org.springframework.test.util.ReflectionTestUtils;
import tools.jackson.core.type.TypeReference;
import tools.jackson.databind.json.JsonMapper;

/**
 * A registry route is a whole path segment: a workspace whose slug starts with one still gets its context. A personal
 * space admits only its owner. The two routes of a team join link open to a signed-in person who is not a member only
 * once the consent gate admits them.
 */
class WorkspaceContextFilterTest extends BaseUnitTest {

    private static final String PERSONAL_SLUG = "me--abcdefghijklmnop";
    private static final String TEAM_SLUG = "course";
    private static final long NEWCOMER = 9L;

    private final WorkspaceRepository workspaces = mock(WorkspaceRepository.class);
    private final MembershipRepository memberships = mock(MembershipRepository.class);
    private final WorkspaceElevationAudit elevationAudit = mock(WorkspaceElevationAudit.class);
    private final FilterChain chain = mock(FilterChain.class);
    private final ConsentGate consent = mock(ConsentGate.class);
    private final WorkspaceContextFilter filter = filter(new StaticListableBeanFactory(Map.of("consentGate", consent))
            .getBeanProvider(ConsentGate.class));

    private WorkspaceContextFilter filter(ObjectProvider<ConsentGate> consentGate) {
        return new WorkspaceContextFilter(
                workspaces,
                memberships,
                mock(CurrentAccountUsers.class),
                mock(WorkspaceSlugHistoryRepository.class),
                JsonMapper.builder().build(),
                elevationAudit,
                mock(WorkspaceActorSelector.class),
                mock(AdminPasskeyAccess.class),
                consentGate);
    }

    static Stream<String> slugsThatStartWithARegistrySegment() {
        return WorkspaceContextFilter.REGISTRY_SEGMENTS.stream()
                .flatMap(segment -> Stream.of(segment + "-team", segment + "1"));
    }

    /** A workspace slug that starts with a registry word is a workspace: here an unknown one, so the answer is 404. */
    @ParameterizedTest
    @MethodSource("slugsThatStartWithARegistrySegment")
    void shouldTreatASlugThatStartsWithARegistrySegmentAsAWorkspace(String slug) throws Exception {
        var response = new MockHttpServletResponse();

        filter.doFilter(get("/workspaces/" + slug + "/context-echo"), response, chain);

        assertThat(response.getStatus()).isEqualTo(404);
        verifyNoInteractions(chain);
    }

    @ParameterizedTest
    @ValueSource(strings = {"/workspaces/providers", "/workspaces/gitlab/groups", "/workspaces/gitlab/preflight"})
    void shouldPassARegistryRouteWithoutAWorkspace(String path) throws Exception {
        var request = get(path);
        var response = new MockHttpServletResponse();

        filter.doFilter(request, response, chain);

        verify(chain).doFilter(request, response);
        verify(workspaces, never()).findAnyKindByWorkspaceSlug(anyString());
    }

    @Test
    void shouldReserveEveryRegistrySegmentAsASlug() {
        assertThat(WorkspaceContextFilter.REGISTRY_SEGMENTS).noneMatch(WorkspaceSlugValidator::isAssignable);
    }

    /** An instance admin is refused another person's personal space before elevation, so no elevation is recorded. */
    @Test
    void shouldRefuseAnInstanceAdminAPersonalSpaceWithoutElevation() throws Exception {
        personalSpace(7L);
        signIn(8L);
        var response = new MockHttpServletResponse();

        filter.doFilter(get("/workspaces/" + PERSONAL_SLUG + "/personal-test/echo"), response, chain);

        assertThat(response.getStatus()).isEqualTo(404);
        verifyNoInteractions(chain, elevationAudit, memberships);
    }

    /** An owner who is an instance admin and holds no active membership is never elevated into the space. */
    @Test
    void shouldNotElevateAnOwnerWithoutAMembership() throws Exception {
        personalSpace(7L);
        signIn(7L);
        var response = new MockHttpServletResponse();

        filter.doFilter(get("/workspaces/" + PERSONAL_SLUG + "/personal-test/echo"), response, chain);

        assertThat(response.getStatus()).isEqualTo(404);
        verifyNoInteractions(chain, elevationAudit);
    }

    /** A person who accepted the transparency notice reaches the preview and the join, as no member they are yet. */
    @ParameterizedTest
    @MethodSource("joinRoutes")
    void shouldOpenAJoinRouteToANonMemberWhomTheConsentGateAdmits(String route) throws Exception {
        teamWorkspace();
        signInAsPerson(NEWCOMER);
        when(consent.admits(NEWCOMER)).thenReturn(true);
        var request = post("/workspaces/" + TEAM_SLUG + route);
        var response = new MockHttpServletResponse();

        filter.doFilter(request, response, chain);

        verify(chain).doFilter(request, response);
    }

    /**
     * A person who has not accepted the transparency notice gets, on a join route of a workspace that exists, the
     * answer that every other route gives a person who is not a member: the answer to a workspace that does not exist.
     * Opening the route would hand the request to the consent gate, whose 428 tells that the workspace exists.
     */
    @ParameterizedTest
    @MethodSource("joinRoutes")
    void shouldAnswerANonMemberWhomTheConsentGateRefusesAsAnUnknownWorkspace(String route) throws Exception {
        teamWorkspace();
        signInAsPerson(NEWCOMER);
        when(consent.admits(NEWCOMER)).thenReturn(false);
        var closed = new MockHttpServletResponse();
        filter.doFilter(get("/workspaces/" + TEAM_SLUG + "/members"), closed, chain);
        var refused = new MockHttpServletResponse();

        filter.doFilter(post("/workspaces/" + TEAM_SLUG + route), refused, chain);

        assertThat(refused.getStatus()).isEqualTo(404);
        assertThat(problem(refused)).isEqualTo(problem(closed));
        assertThat(problem(refused)).containsEntry("detail", WorkspaceNotFound.detail(TEAM_SLUG));
        verifyNoInteractions(chain, elevationAudit);
    }

    /** Where no consent gate runs, as in the test profile, the join routes open as the gate would let them. */
    @Test
    void shouldOpenAJoinRouteWhereNoConsentGateRuns() throws Exception {
        teamWorkspace();
        signInAsPerson(NEWCOMER);
        var request = post("/workspaces/" + TEAM_SLUG + "/team-projects/joins");
        var response = new MockHttpServletResponse();

        filter(new StaticListableBeanFactory().getBeanProvider(ConsentGate.class))
                .doFilter(request, response, chain);

        verify(chain).doFilter(request, response);
    }

    /** The gate opens the two routes and nothing more: any other route stays closed to a person who is not a member. */
    @ParameterizedTest
    @ValueSource(
            strings = {
                "/team-projects/joins/",
                "/team-projects/join-preview/x",
                "/team-projects",
                "/members",
                "/admin/team-projects"
            })
    void shouldKeepEveryOtherRouteClosedToAConsentedNonMember(String route) throws Exception {
        teamWorkspace();
        signInAsPerson(NEWCOMER);
        // The gate would admit the person: the route itself is what stays closed.
        lenient().when(consent.admits(NEWCOMER)).thenReturn(true);
        var response = new MockHttpServletResponse();

        filter.doFilter(post("/workspaces/" + TEAM_SLUG + route), response, chain);

        assertThat(response.getStatus()).isEqualTo(404);
        verifyNoInteractions(chain);
    }

    static Stream<String> joinRoutes() {
        return WorkspaceContextFilter.JOIN_LINK_ROUTES.stream();
    }

    @AfterEach
    void signOut() {
        SecurityContextHolder.clearContext();
    }

    private void personalSpace(long ownerId) {
        var space = Workspace.create(PERSONAL_SLUG, "Personal space", PERSONAL_SLUG, AccountType.USER);
        ReflectionTestUtils.setField(space, "id", 1L);
        ReflectionTestUtils.setField(space, "kind", WorkspaceKind.PERSONAL);
        ReflectionTestUtils.setField(space, "personalAccountId", ownerId);
        when(workspaces.findAnyKindByWorkspaceSlug(PERSONAL_SLUG)).thenReturn(Optional.of(space));
    }

    private void teamWorkspace() {
        var course = Workspace.create(TEAM_SLUG, "Course", TEAM_SLUG, AccountType.ORG);
        ReflectionTestUtils.setField(course, "id", 2L);
        when(workspaces.findAnyKindByWorkspaceSlug(TEAM_SLUG)).thenReturn(Optional.of(course));
    }

    /** A person with no instance role, signed in as {@code accountId}. */
    private static void signInAsPerson(long accountId) {
        var jwt = Jwt.withTokenValue("token")
                .header("alg", "none")
                .subject(Long.toString(accountId))
                .claim("roles", List.of())
                .build();
        SecurityContextHolder.getContext().setAuthentication(new JwtAuthenticationToken(jwt));
    }

    /** The parts of the problem that could tell one refusal from another; its instance names the requested path. */
    private static Map<String, Object> problem(MockHttpServletResponse response) throws Exception {
        Map<String, Object> body = new LinkedHashMap<>(JsonMapper.builder()
                .build()
                .readValue(response.getContentAsString(), new TypeReference<Map<String, Object>>() {}));
        body.keySet().retainAll(Set.of("type", "title", "status", "detail"));
        return body;
    }

    /** An instance admin, signed in as {@code accountId}. */
    private static void signIn(long accountId) {
        var jwt = Jwt.withTokenValue("token")
                .header("alg", "none")
                .subject(Long.toString(accountId))
                .claim("roles", List.of(SecurityUtils.APP_ADMIN_AUTHORITY))
                .build();
        SecurityContextHolder.getContext().setAuthentication(new JwtAuthenticationToken(jwt));
    }

    /** A request to {@code path}, given relative to the API. */
    private static MockHttpServletRequest get(String path) {
        return request("GET", path);
    }

    private static MockHttpServletRequest post(String path) {
        return request("POST", path);
    }

    private static MockHttpServletRequest request(String method, String path) {
        var request = new MockHttpServletRequest(method, ApiPath.of(path));
        request.setRequestURI(ApiPath.of(path));
        return request;
    }
}

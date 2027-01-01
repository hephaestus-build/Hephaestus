package de.tum.cit.aet.hephaestus.organizations.workspaces.context;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import de.tum.cit.aet.hephaestus.accounts.account.access.SecurityUtils;
import de.tum.cit.aet.hephaestus.accounts.identities.access.CurrentScmIdentityHolder;
import de.tum.cit.aet.hephaestus.accounts.identities.spi.GitProviderRegistry.ActorProfile;
import de.tum.cit.aet.hephaestus.accounts.signin.spi.AdminPasskeyAccess;
import de.tum.cit.aet.hephaestus.organizations.workspaces.AccountType;
import de.tum.cit.aet.hephaestus.organizations.workspaces.CurrentAccountUsers;
import de.tum.cit.aet.hephaestus.organizations.workspaces.Membership;
import de.tum.cit.aet.hephaestus.organizations.workspaces.MembershipRepository;
import de.tum.cit.aet.hephaestus.organizations.workspaces.Workspace;
import de.tum.cit.aet.hephaestus.organizations.workspaces.Workspace.WorkspaceStatus;
import de.tum.cit.aet.hephaestus.organizations.workspaces.WorkspaceActorSelector;
import de.tum.cit.aet.hephaestus.organizations.workspaces.WorkspaceKind;
import de.tum.cit.aet.hephaestus.organizations.workspaces.WorkspaceRepository;
import de.tum.cit.aet.hephaestus.organizations.workspaces.WorkspaceSlugHistoryRepository;
import de.tum.cit.aet.hephaestus.organizations.workspaces.validation.WorkspaceSlugValidator;
import de.tum.cit.aet.hephaestus.platform.audit.spi.AuditLog;
import de.tum.cit.aet.hephaestus.platform.tenancy.OrganizationContext;
import de.tum.cit.aet.hephaestus.platform.tenancy.OrganizationJobs;
import de.tum.cit.aet.hephaestus.platform.web.ApiPath;
import de.tum.cit.aet.hephaestus.testconfig.BaseUnitTest;
import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.stream.Stream;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.MethodSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.security.oauth2.server.resource.authentication.JwtAuthenticationToken;
import org.springframework.test.util.ReflectionTestUtils;
import tools.jackson.databind.json.JsonMapper;

/**
 * A registry route is a whole path segment: a workspace whose slug starts with one still gets its context. A personal
 * space admits only its owner.
 */
class WorkspaceContextFilterTest extends BaseUnitTest {

    private static final String PERSONAL_SLUG = "me--abcdefghijklmnop";

    private final WorkspaceRepository workspaces = mock(WorkspaceRepository.class);
    private final MembershipRepository memberships = mock(MembershipRepository.class);
    private final AuditLog auditLog = mock(AuditLog.class);
    private final CurrentAccountUsers linked = mock(CurrentAccountUsers.class);
    private final FilterChain chain = mock(FilterChain.class);
    private final WorkspaceContextFilter filter = new WorkspaceContextFilter(
            workspaces,
            memberships,
            linked,
            mock(WorkspaceSlugHistoryRepository.class),
            JsonMapper.builder().build(),
            auditLog,
            mock(WorkspaceActorSelector.class),
            mock(AdminPasskeyAccess.class),
            mock(ElevationRefusingRoutes.class));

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
    @ValueSource(strings = {"/workspaces/gitlab/groups", "/workspaces/gitlab/token-validation"})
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

    /** The status routes of a suspended workspace go on to the role check, which asks a signed-out caller to sign in. */
    @ParameterizedTest
    @CsvSource({"/status, 401", "/status/erasure, 401", "/statuses, 404", "/status-report, 404"})
    void shouldOpenASuspendedWorkspaceOnlyForTheWholeStatusSegment(String route, int answer) throws Exception {
        var suspended = Workspace.create("suspended", "Suspended", "suspended", AccountType.ORG);
        ReflectionTestUtils.setField(suspended, "id", 1L);
        ReflectionTestUtils.setField(suspended, "status", WorkspaceStatus.SUSPENDED);
        when(workspaces.findAnyKindByWorkspaceSlug("suspended")).thenReturn(Optional.of(suspended));
        var response = new MockHttpServletResponse();

        filter.doFilter(get("/workspaces/suspended" + route), response, chain);

        assertThat(response.getStatus()).isEqualTo(answer);
        verifyNoInteractions(chain);
    }

    @Test
    void shouldKeepBothMemberIdentitiesWhenThereIsNoSingleActor() throws Exception {
        var team = Workspace.create("team", "Team", "team", AccountType.ORG);
        ReflectionTestUtils.setField(team, "id", 701L);
        when(workspaces.findAnyKindByWorkspaceSlug("team")).thenReturn(Optional.of(team));
        var member = new Membership();
        member.setRole(Membership.WorkspaceRole.MEMBER);
        when(memberships.findByWorkspace_IdAndId_AccountId(701L, 42L)).thenReturn(Optional.of(member));
        when(linked.resolve())
                .thenReturn(List.of(
                        new ActorProfile(11L, 1L, "GITHUB", "https://github.com", "9", "ada", "Ada", true),
                        new ActorProfile(22L, 2L, "GITLAB", "https://gitlab.com", "42", "coder", "Ada", true)));
        signIn(42L);

        filter.doFilter(get("/workspaces/team/context-echo"), new MockHttpServletResponse(), (_, _) -> {
            assertThat(CurrentScmIdentityHolder.getUserId()).isEmpty();
            assertThat(CurrentScmIdentityHolder.getAccountActorIds()).containsExactlyInAnyOrder(11L, 22L);
        });
        assertThat(CurrentScmIdentityHolder.getAccountActorIds()).isEmpty();
    }

    @Test
    void shouldRefuseAnInstanceAdminWithoutAnEmergencyGrant() throws Exception {
        var team = Workspace.create("team", "Team", "team", AccountType.ORG);
        team.setId(701L);
        when(workspaces.findAnyKindByWorkspaceSlug("team")).thenReturn(Optional.of(team));
        signIn(42L);
        var response = new MockHttpServletResponse();
        filter.doFilter(get("/workspaces/team/context-echo"), response, (_, _) -> {
            throw new AssertionError("An instance role gave access");
        });
        assertThat(response.getStatus()).isEqualTo(404);
        verifyNoInteractions(auditLog);
    }

    @Test
    void shouldScopeElevationToOneWorkspaceAndClearItWhenTheRequestFails() {
        var team = Workspace.create("team", "Team", "team", AccountType.ORG);
        ReflectionTestUtils.setField(team, "id", 701L);
        var first = new OrganizationContext(1, "first.example.test", true);
        var second = new OrganizationContext(2, "second.example.test", false);
        var route = mock(MembershipRepository.EmergencyRoute.class);
        when(route.getHost()).thenReturn(second.host());
        when(route.getOrganizationId()).thenReturn(second.id());
        when(route.getGrantId()).thenReturn(33L);
        when(route.getOrganizationName()).thenReturn("School");
        when(route.getExpiresAt()).thenReturn(Instant.parse("2027-01-01T01:00:00Z"));
        when(memberships.emergencyRoute(701L, 42L)).thenReturn(Optional.of(route));
        when(workspaces.findById(701L)).thenAnswer(call -> {
            assertThat(OrganizationContext.current()).contains(second);
            assertThat(OrganizationJobs.currentWorkspace()).contains(701L);
            return Optional.of(team);
        });
        signIn(42L);
        var elevation = new RequestElevatedAccess();
        var failure = new ServletException();
        first.bind().run(() -> {
            assertThatThrownBy(() -> filter.doFilter(
                            get("/workspaces/~701/context-echo"), new MockHttpServletResponse(), (_, _) -> {
                                assertThat(elevation.grantId(701L)).isEqualTo(33L);
                                assertThat(WorkspaceElevationContext.grant(701L))
                                        .contains(33L);
                                assertThat(WorkspaceContextHolder.getContext().slug())
                                        .isEqualTo("~701");
                                assertThat(CurrentScmIdentityHolder.getAccountActors())
                                        .isEmpty();
                                assertThat(elevation.grantId(702L)).isNull();
                                throw failure;
                            }))
                    .isSameAs(failure);
            assertThat(OrganizationContext.current()).contains(first);
        });
        verify(auditLog).elevatedAccess(42L, 701L);
        assertThat(elevation.grantId(701L)).isNull();
        assertThat(OrganizationJobs.currentWorkspace()).isEmpty();
        verifyNoInteractions(linked);
    }

    @ParameterizedTest
    @ValueSource(strings = {"~701", "~0", "~001", "~", "~invalid", "~9223372036854775808"})
    void shouldHideAnEmergencyAddressWithoutAGrantOrOnAnotherHost(String address) throws Exception {
        signIn(42L);
        for (var host : List.of(
                new OrganizationContext(1, "first.example.test", true),
                new OrganizationContext(2, "second.example.test", false))) {
            var response = new MockHttpServletResponse();
            host.bind().call(() -> {
                filter.doFilter(get("/workspaces/" + address + "/context-echo"), response, chain);
                return null;
            });
            assertThat(response.getStatus()).isEqualTo(404);
        }
        verifyNoInteractions(chain, linked, workspaces, auditLog);
    }

    /** An instance admin is refused another person's personal space before elevation, so no elevation is recorded. */
    @Test
    void shouldRefuseAnInstanceAdminAPersonalSpaceWithoutElevation() throws Exception {
        personalSpace(7L);
        signIn(8L);
        var response = new MockHttpServletResponse();

        filter.doFilter(get("/workspaces/" + PERSONAL_SLUG + "/personal-test/echo"), response, chain);

        assertThat(response.getStatus()).isEqualTo(404);
        verifyNoInteractions(chain, auditLog, memberships);
    }

    /** An owner who is an instance admin and holds no active membership is never elevated into the space. */
    @Test
    void shouldNotElevateAnOwnerWithoutAMembership() throws Exception {
        personalSpace(7L);
        signIn(7L);
        var response = new MockHttpServletResponse();

        filter.doFilter(get("/workspaces/" + PERSONAL_SLUG + "/personal-test/echo"), response, chain);

        assertThat(response.getStatus()).isEqualTo(404);
        verifyNoInteractions(chain, auditLog);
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
        var request = new MockHttpServletRequest("GET", ApiPath.of(path));
        request.setRequestURI(ApiPath.of(path));
        return request;
    }
}

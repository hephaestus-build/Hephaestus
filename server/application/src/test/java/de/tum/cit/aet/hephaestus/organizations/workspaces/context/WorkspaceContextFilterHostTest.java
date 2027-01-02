package de.tum.cit.aet.hephaestus.organizations.workspaces.context;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import de.tum.cit.aet.hephaestus.accounts.account.principal.AccountPrincipal;
import de.tum.cit.aet.hephaestus.accounts.signin.spi.AdminPasskeyAccess;
import de.tum.cit.aet.hephaestus.context.entities.items.spi.CaptureRefusedException;
import de.tum.cit.aet.hephaestus.organizations.workspaces.AccountType;
import de.tum.cit.aet.hephaestus.organizations.workspaces.CurrentAccountUsers;
import de.tum.cit.aet.hephaestus.organizations.workspaces.Membership;
import de.tum.cit.aet.hephaestus.organizations.workspaces.Membership.WorkspaceRole;
import de.tum.cit.aet.hephaestus.organizations.workspaces.MembershipRepository;
import de.tum.cit.aet.hephaestus.organizations.workspaces.Workspace;
import de.tum.cit.aet.hephaestus.organizations.workspaces.WorkspaceActorSelector;
import de.tum.cit.aet.hephaestus.organizations.workspaces.WorkspaceRepository;
import de.tum.cit.aet.hephaestus.organizations.workspaces.WorkspaceSlugHistoryRepository;
import de.tum.cit.aet.hephaestus.platform.audit.spi.AuditLog;
import de.tum.cit.aet.hephaestus.platform.web.ApiPath;
import de.tum.cit.aet.hephaestus.platform.web.ProblemResponse;
import de.tum.cit.aet.hephaestus.testconfig.BaseUnitTest;
import jakarta.servlet.FilterChain;
import java.time.Instant;
import java.util.Optional;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpHeaders;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.web.authentication.preauth.PreAuthenticatedAuthenticationToken;
import org.springframework.test.util.ReflectionTestUtils;
import tools.jackson.databind.json.JsonMapper;

/**
 * An editor host's request keeps the workspace that its authenticator verified (ADR 0175 rule 4). A change that lands
 * between the authenticator and this filter, such as a rename, a suspension or a leave, answers like an unknown team:
 * never a redirect and never the body of another 404. Case table B6.
 */
class WorkspaceContextFilterHostTest extends BaseUnitTest {

    private static final long ACCOUNT = 9L;
    private static final long VERIFIED = 5L;

    private final WorkspaceRepository workspaces = mock(WorkspaceRepository.class);
    private final MembershipRepository memberships = mock(MembershipRepository.class);
    private final WorkspaceSlugHistoryRepository history = mock(WorkspaceSlugHistoryRepository.class);
    private final FilterChain chain = mock(FilterChain.class);
    private final WorkspaceContextFilter filter = new WorkspaceContextFilter(
            workspaces,
            memberships,
            mock(CurrentAccountUsers.class),
            history,
            JsonMapper.builder().build(),
            mock(AuditLog.class),
            mock(WorkspaceActorSelector.class),
            mock(AdminPasskeyAccess.class),
            mock(ElevationRefusingRoutes.class));

    @AfterEach
    void signOut() {
        SecurityContextHolder.clearContext();
    }

    @Test
    void shouldPassTheWorkspaceThatTheAuthenticatorVerified() throws Exception {
        hostSession(VERIFIED);
        when(workspaces.findAnyKindByWorkspaceSlug("course")).thenReturn(Optional.of(workspace(VERIFIED, "course")));
        member(VERIFIED);
        var request = get("/workspaces/course/host/workflows");
        var response = new MockHttpServletResponse();

        filter.doFilter(request, response, chain);

        verify(chain).doFilter(request, response);
    }

    // The workspace was renamed after the authenticator read the current slug: the old slug is only in the history.
    @Test
    void shouldAnswerTheUnknownWorkspaceAndNeverRedirectWhenTheSlugWasRenamedAfterTheAuthenticator() throws Exception {
        hostSession(VERIFIED);
        when(workspaces.findAnyKindByWorkspaceSlug("course")).thenReturn(Optional.empty());

        var response = refused("/workspaces/course/host/workflows");

        assertThat(response.getHeader(HttpHeaders.LOCATION)).isNull();
        verifyNoInteractions(memberships);
        verify(history, never()).findFirstByOldSlugOrderByChangedAtDesc("course");
        verifyNoInteractions(chain);
    }

    @Test
    void shouldAnswerTheUnknownWorkspaceWhenTheSlugNowNamesAnotherWorkspace() throws Exception {
        hostSession(VERIFIED);
        when(workspaces.findAnyKindByWorkspaceSlug("course")).thenReturn(Optional.of(workspace(6L, "course")));

        refused("/workspaces/course/host/workflows");

        verifyNoInteractions(chain);
    }

    @Test
    void shouldAnswerTheUnknownWorkspaceWhenTheWorkspaceWasSuspendedAfterTheAuthenticator() throws Exception {
        hostSession(VERIFIED);
        var suspended = workspace(VERIFIED, "course");
        suspended.suspend();
        when(workspaces.findAnyKindByWorkspaceSlug("course")).thenReturn(Optional.of(suspended));

        refused("/workspaces/course/host/workflows");

        verifyNoInteractions(chain);
    }

    @Test
    void shouldAnswerTheUnknownWorkspaceWhenTheAccountLeftTheWorkspaceAfterTheAuthenticator() throws Exception {
        hostSession(VERIFIED);
        when(workspaces.findAnyKindByWorkspaceSlug("course")).thenReturn(Optional.of(workspace(VERIFIED, "course")));
        var left = mock(Membership.class);
        when(left.getLeftAt()).thenReturn(Instant.now());
        when(memberships.findByWorkspace_IdAndId_AccountId(VERIFIED, ACCOUNT)).thenReturn(Optional.of(left));

        refused("/workspaces/course/host/workflows");

        verifyNoInteractions(chain);
    }

    // The host guard reads the membership, and the role resolution reads it again. A leave between the two reads must
    // not end in the generic workspace body: the host gets the unknown-workspace body at every refusal.
    @Test
    void shouldAnswerTheUnknownWorkspaceWhenTheAccountLeavesBetweenTheTwoMembershipReads() throws Exception {
        hostSession(VERIFIED);
        when(workspaces.findAnyKindByWorkspaceSlug("course")).thenReturn(Optional.of(workspace(VERIFIED, "course")));
        when(memberships.findByWorkspace_IdAndId_AccountId(VERIFIED, ACCOUNT))
                .thenReturn(Optional.of(mock(Membership.class)))
                .thenReturn(Optional.empty());

        refused("/workspaces/course/host/workflows");

        verifyNoInteractions(chain);
    }

    // An account principal that no authenticator verified a workspace for is no host request that this filter may
    // serve.
    @Test
    void shouldAnswerTheUnknownWorkspaceForAnAccountPrincipalWithNoVerifiedWorkspace() throws Exception {
        hostSession(null);
        when(workspaces.findAnyKindByWorkspaceSlug("course")).thenReturn(Optional.of(workspace(VERIFIED, "course")));

        refused("/workspaces/course/host/workflows");

        verifyNoInteractions(chain);
    }

    private MockHttpServletResponse refused(String path) throws Exception {
        var response = new MockHttpServletResponse();
        String requestId = "0123456789abcdef0123456789abcdef";
        response.setHeader("X-Request-Id", requestId);

        filter.doFilter(get(path), response, chain);

        var mapper = JsonMapper.builder().build();
        var body = mapper.readTree(response.getContentAsString());
        assertThat(response.getStatus()).isEqualTo(404);
        assertThat(response.getContentType()).isEqualTo("application/problem+json");
        assertThat(response.getHeader("X-Request-Id")).isEqualTo(requestId);
        // A filter names the request but supplies no instance URI.
        assertThat(body).isEqualTo(mapper.readTree("""
            {
              "type": "https://docs.hephaestus.build/contributor/api-error-handling#unknown-workspace",
              "title": "Not Found",
              "status": 404,
              "detail": "This workspace does not exist.",
              "reason": "UNAVAILABLE",
              "requestId": "0123456789abcdef0123456789abcdef"
            }
            """));

        var submission = new MockHttpServletResponse();
        submission.setHeader("X-Request-Id", requestId);
        ProblemResponse.write(
                submission,
                new CaptureRefusedException(CaptureRefusedException.Reason.WORKSPACE_UNAVAILABLE).getBody());
        assertThat(body).isEqualTo(mapper.readTree(submission.getContentAsString()));
        return response;
    }

    private static Workspace workspace(long id, String slug) {
        var workspace = Workspace.create(slug, "Course", slug, AccountType.USER);
        ReflectionTestUtils.setField(workspace, "id", id);
        return workspace;
    }

    private void member(long workspaceId) {
        var member = mock(Membership.class);
        when(member.getRole()).thenReturn(WorkspaceRole.MEMBER);
        when(memberships.findByWorkspace_IdAndId_AccountId(workspaceId, ACCOUNT))
                .thenReturn(Optional.of(member));
    }

    /** The host session of {@code ACCOUNT}, as the host chain sets it after it verified {@code workspaceId}. */
    private static void hostSession(@Nullable Long workspaceId) {
        AccountPrincipal principal = new AccountPrincipal() {
            @Override
            public long accountId() {
                return ACCOUNT;
            }

            @Override
            public @Nullable Long verifiedWorkspaceId() {
                return workspaceId;
            }
        };
        SecurityContextHolder.getContext().setAuthentication(new PreAuthenticatedAuthenticationToken(principal, null));
    }

    private static MockHttpServletRequest get(String path) {
        var request = new MockHttpServletRequest("GET", ApiPath.of(path));
        request.setRequestURI(ApiPath.of(path));
        return request;
    }
}

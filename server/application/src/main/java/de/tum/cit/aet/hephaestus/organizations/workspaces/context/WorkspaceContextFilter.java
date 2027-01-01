package de.tum.cit.aet.hephaestus.organizations.workspaces.context;

import de.tum.cit.aet.hephaestus.accounts.account.access.SecurityUtils;
import de.tum.cit.aet.hephaestus.accounts.account.principal.AccountPrincipal;
import de.tum.cit.aet.hephaestus.accounts.identities.access.CurrentScmIdentityHolder;
import de.tum.cit.aet.hephaestus.accounts.identities.spi.GitProviderRegistry.ActorProfile;
import de.tum.cit.aet.hephaestus.accounts.signin.spi.AdminPasskeyAccess;
import de.tum.cit.aet.hephaestus.organizations.workspaces.CurrentAccountUsers;
import de.tum.cit.aet.hephaestus.organizations.workspaces.Membership.WorkspaceRole;
import de.tum.cit.aet.hephaestus.organizations.workspaces.MembershipRepository;
import de.tum.cit.aet.hephaestus.organizations.workspaces.Workspace;
import de.tum.cit.aet.hephaestus.organizations.workspaces.WorkspaceActorSelector;
import de.tum.cit.aet.hephaestus.organizations.workspaces.WorkspaceAdmission;
import de.tum.cit.aet.hephaestus.organizations.workspaces.WorkspaceRepository;
import de.tum.cit.aet.hephaestus.organizations.workspaces.WorkspaceSlugHistoryRepository;
import de.tum.cit.aet.hephaestus.organizations.workspaces.dto.WorkspaceDTO.EmergencyVisitDTO;
import de.tum.cit.aet.hephaestus.platform.audit.spi.AuditLog;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import de.tum.cit.aet.hephaestus.platform.telemetry.logging.StructuredLogKeys;
import de.tum.cit.aet.hephaestus.platform.tenancy.OrganizationContext;
import de.tum.cit.aet.hephaestus.platform.tenancy.OrganizationJobs;
import de.tum.cit.aet.hephaestus.platform.web.ApiPath;
import de.tum.cit.aet.hephaestus.platform.web.ProblemResponse;
import de.tum.cit.aet.hephaestus.platform.web.RequestReference;
import de.tum.cit.aet.hephaestus.platform.web.errors.RefusalProblem;
import jakarta.servlet.Filter;
import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.ServletRequest;
import jakarta.servlet.ServletResponse;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.regex.Pattern;
import org.jspecify.annotations.Nullable;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.slf4j.MDC;
import org.springframework.context.annotation.Profile;
import org.springframework.core.annotation.Order;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ProblemDetail;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.stereotype.Component;
import org.springframework.web.ErrorResponseException;
import org.springframework.web.util.UriUtils;
import tools.jackson.databind.ObjectMapper;

/**
 * Scopes slugged workspace routes after authentication. Inactive workspaces are hidden except on
 * lifecycle routes that must inspect or change their status, and while an instance admin appoints an owner of a closed one.
 */
@ConditionalOnServerRole
@Component
@Order(WorkspaceContextFilter.ORDER)
@Profile("!specs")
public class WorkspaceContextFilter implements Filter {

    public static final int ORDER = -5;

    private static final Logger log = LoggerFactory.getLogger(WorkspaceContextFilter.class);

    private static final Pattern WORKSPACE_PATH_PATTERN = Pattern.compile("^/workspaces/([a-z0-9-]{1,64})(/.*)?$");

    /**
     * First segments under {@code /workspaces/} that name a registry route, not a workspace. Each one is a reserved
     * slug, so no workspace can have it. The filter compares whole segments: {@code gitlab-team} is a workspace.
     */
    static final Set<String> REGISTRY_SEGMENTS = Set.of("gitlab");

    private final WorkspaceRepository workspaceRepository;
    private final MembershipRepository workspaceMembershipRepository;
    private final CurrentAccountUsers currentAccountUsers;
    private final WorkspaceSlugHistoryRepository workspaceSlugHistoryRepository;
    private final ObjectMapper objectMapper;
    private final AuditLog auditLog;
    private final WorkspaceActorSelector actorSelector;
    private final AdminPasskeyAccess passkeyAccess;
    private final ElevationRefusingRoutes elevationRefusingRoutes;

    public WorkspaceContextFilter(
            WorkspaceRepository workspaceRepository,
            MembershipRepository workspaceMembershipRepository,
            CurrentAccountUsers currentAccountUsers,
            WorkspaceSlugHistoryRepository workspaceSlugHistoryRepository,
            ObjectMapper objectMapper,
            AuditLog auditLog,
            WorkspaceActorSelector actorSelector,
            AdminPasskeyAccess passkeyAccess,
            ElevationRefusingRoutes elevationRefusingRoutes) {
        this.workspaceRepository = workspaceRepository;
        this.workspaceMembershipRepository = workspaceMembershipRepository;
        this.currentAccountUsers = currentAccountUsers;
        this.workspaceSlugHistoryRepository = workspaceSlugHistoryRepository;
        this.objectMapper = objectMapper;
        this.auditLog = auditLog;
        this.actorSelector = actorSelector;
        this.passkeyAccess = passkeyAccess;
        this.elevationRefusingRoutes = elevationRefusingRoutes;
    }

    @Override
    public void doFilter(ServletRequest request, ServletResponse response, FilterChain chain)
            throws IOException, ServletException {
        if (!(request instanceof HttpServletRequest httpRequest)
                || !(response instanceof HttpServletResponse httpResponse)) {
            chain.doFilter(request, response);
            return;
        }

        String path = ApiPath.relative(httpRequest);

        // A path outside the API, and the workspace registry root, carry no slug.
        if (path == null || "/workspaces".equals(path) || "/workspaces/".equals(path)) {
            chain.doFilter(request, response);
            return;
        }

        if (!path.startsWith("/workspaces/")) {
            // Not a workspace-scoped path, continue without context (allows /workspaces root
            // endpoints)
            chain.doFilter(request, response);
            return;
        }

        if (path.startsWith("/workspaces/~")) {
            emergency(httpRequest, httpResponse, chain, path);
            return;
        }

        var matcher = WORKSPACE_PATH_PATTERN.matcher(path);

        if (!matcher.matches()) {
            sendWorkspaceSlugValidationError(httpResponse, extractInvalidSlug(path));
            return;
        }
        // A registry route names a reserved word where a slug would be, so no workspace has it.
        if (REGISTRY_SEGMENTS.contains(matcher.group(1))) {
            chain.doFilter(request, response);
            return;
        }

        String slug = matcher.group(1);
        String method = httpRequest.getMethod();
        String remainingPath = matcher.group(2) != null ? matcher.group(2) : "";
        boolean isBasePath = remainingPath.isBlank() || "/".equals(remainingPath);
        boolean isStatusPath = "/status".equals(remainingPath) || remainingPath.startsWith("/status/");

        try {
            var workspaceOpt = workspaceRepository.findAnyKindByWorkspaceSlug(slug);

            // An editor host's request keeps the workspace that its authenticator verified. A rename, a suspension or
            // a leave that landed since then answers like an unknown workspace, and a slug in the history never
            // redirects.
            var authentication = SecurityContextHolder.getContext().getAuthentication();
            AccountPrincipal hostAccount =
                    authentication != null && authentication.getPrincipal() instanceof AccountPrincipal principal
                            ? principal
                            : null;
            boolean host = hostAccount != null;
            if (hostAccount != null && !hostWorkspaceStands(hostAccount, workspaceOpt.orElse(null))) {
                sendNotFound(httpResponse, slug, true);
                return;
            }

            if (workspaceOpt.isEmpty()) {
                if (handleSlugRedirect(httpRequest, httpResponse, slug, remainingPath)) {
                    return;
                }
                sendWorkspaceNotFoundError(httpResponse, slug);
                return;
            }

            var workspace = workspaceOpt.get();
            // The filter's own records name the workspace too, such as a refusal. Only the operator reads them: the
            // answer to a caller who is neither a member nor an instance admin stays the one for an unknown workspace.
            MDC.put(StructuredLogKeys.WORKSPACE_ID, String.valueOf(workspace.getId()));

            boolean isReadRequest = "GET".equalsIgnoreCase(method) || "HEAD".equalsIgnoreCase(method);
            boolean allowLifecycleDelete = isBasePath && "DELETE".equalsIgnoreCase(method);
            // The web app reads the caller's own role to open the administration of a suspended workspace.
            boolean isOwnMembershipRead = isReadRequest && "/members/me".equals(remainingPath);
            boolean allowNonActive =
                    isStatusPath || (isBasePath && isReadRequest) || allowLifecycleDelete || isOwnMembershipRead;

            if (!WorkspaceAdmission.serves(workspace) && !allowNonActive) {
                log.debug(
                        "Denied workspace access: reason=nonActiveStatus, workspaceId={}," + " status={}",
                        workspace.getId(),
                        workspace.getStatus());
                sendNotFound(httpResponse, slug, host);
                return;
            }

            // A personal space admits only its owner, before any elevation. Everyone else gets the answer for a
            // workspace that does not exist, and no elevation is recorded. A signed-out request goes on to ask the
            // person to sign in.
            if (workspace.isPersonal()
                    && SecurityUtils.getCurrentAccountId()
                            .filter(account -> !account.equals(workspace.getPersonalAccountId()))
                            .isPresent()) {
                log.debug("Denied workspace access: reason=notPersonalOwner, workspaceId={}", workspace.getId());
                sendNotFound(httpResponse, slug, host);
                return;
            }
            MembershipResolution membership = fetchUserRoles(workspace);
            Set<WorkspaceRole> roles = membership.roles();

            if (roles.isEmpty()) {
                // A signed-in account without a linked provider identity is still signed in: it lacks membership.
                if (SecurityUtils.getCurrentAccountId().isEmpty()) {
                    sendWorkspaceUnauthorizedError(httpResponse, slug);
                } else {
                    // A non-member gets the answer for a workspace that does not exist, as GitHub and GitLab
                    // do, so a signed-in account cannot learn which workspaces exist.
                    log.debug("Denied workspace access: reason=notMember, workspaceId={}", workspace.getId());
                    sendNotFound(httpResponse, slug, host);
                }
                return;
            }

            // A request carries no GitHub App installation: no handler reads it, and a lookup per request would only
            // feed a log field. A sync run sets its own.
            WorkspaceContext context = WorkspaceContext.fromWorkspace(workspace, roles, null);

            if (WorkspaceContextHolder.getContext() != null) {
                log.warn("Detected context leak: reason=contextAlreadySet, workspaceId={}", workspace.getId());
            }

            WorkspaceContextHolder.setContext(context);

            OrganizationJobs.workspace(context.id()).call(() -> {
                var actor = actorSelector.select(
                        workspace.getId(),
                        membership.actors().stream().map(ActorProfile::actorId).toList());
                CurrentScmIdentityHolder.set(actor.orElse(null), membership.actors());

                log.debug("Set workspace context: workspaceId={}, roles={}", context.id(), context.roles());

                chain.doFilter(request, response);
                return null;
            });
        } catch (IOException | ServletException | RuntimeException error) {
            throw error;
        } catch (Exception error) {
            throw new ServletException(error);
        } finally {
            WorkspaceContextHolder.clearContext();
            WorkspaceElevationContext.clear();
            CurrentScmIdentityHolder.clear();
        }
    }

    private boolean admitsEmergency(Workspace team, String[] address, String method) {
        if (team.isPersonal()) return false;
        if (WorkspaceAdmission.serves(team)) return true;
        if (address.length != 2 || !WorkspaceAdmission.admitsOwnerAppointment(team)) return false;
        if ("members/owner".equals(address[1]) && "POST".equals(method)) return true;
        return "members".equals(address[1])
                && "GET".equals(method)
                && workspaceMembershipRepository
                        .findOwnerAccountIds(team.getId())
                        .isEmpty();
    }

    private void emergency(HttpServletRequest request, HttpServletResponse response, FilterChain chain, String path)
            throws IOException, ServletException {
        var address = path.substring("/workspaces/".length()).split("/", 2);
        String slug = address[0];
        var account = SecurityUtils.getCurrentAccountId().orElse(null);
        var authentication = SecurityContextHolder.getContext().getAuthentication();
        if (account == null
                || !SecurityUtils.isSuperAdmin()
                || authentication == null
                || !(authentication.getPrincipal() instanceof Jwt token)
                || token.hasClaim("sid")
                || OrganizationContext.current()
                        .filter(OrganizationContext::first)
                        .isEmpty()
                || !slug.matches("~[1-9][0-9]{0,18}")
                || elevationRefusingRoutes.refuse(request)) {
            sendWorkspaceNotFoundError(response, slug);
            return;
        }
        long workspaceId;
        try {
            workspaceId = Long.parseLong(slug.substring(1));
        } catch (NumberFormatException overflow) {
            sendWorkspaceNotFoundError(response, slug);
            return;
        }
        var route = workspaceMembershipRepository
                .emergencyRoute(workspaceId, account)
                .orElse(null);
        if (route == null) {
            sendWorkspaceNotFoundError(response, slug);
            return;
        }
        // Prove the actor on the first host. The customer does not have a copy of that account.
        try {
            passkeyAccess.requireWorkspaceAdmin(
                    true, true, !"GET".equals(request.getMethod()) && !"HEAD".equals(request.getMethod()));
        } catch (ErrorResponseException challenge) {
            response.setStatus(challenge.getStatusCode().value());
            response.setContentType("application/problem+json");
            objectMapper.writeValue(response.getWriter(), RequestReference.name(challenge.getBody(), response));
            return;
        }
        var target = new OrganizationContext(
                route.getOrganizationId(),
                route.getHost(),
                OrganizationContext.current().orElseThrow().id() == route.getOrganizationId());
        try {
            (target.first() ? target.bind() : target.fromFirstHost())
                    .call(() -> OrganizationJobs.workspace(workspaceId).call(() -> {
                        var team = workspaceRepository.findById(workspaceId).orElse(null);
                        if (team == null || !admitsEmergency(team, address, request.getMethod())) {
                            sendWorkspaceNotFoundError(response, slug);
                            return null;
                        }
                        var context = new WorkspaceContext(
                                workspaceId,
                                slug,
                                team.getDisplayName(),
                                team.getAccountType(),
                                null,
                                Set.of(WorkspaceRole.ADMIN),
                                team.getKind());
                        WorkspaceContextHolder.setContext(context);
                        WorkspaceElevationContext.set(
                                workspaceId,
                                new EmergencyVisitDTO(
                                        route.getGrantId(),
                                        route.getOrganizationId(),
                                        route.getOrganizationName(),
                                        route.getExpiresAt()));
                        auditLog.elevatedAccess(account, workspaceId);
                        chain.doFilter(request, response);
                        return null;
                    }));
        } catch (IOException | ServletException | RuntimeException error) {
            throw error;
        } catch (Exception error) {
            throw new ServletException(error);
        } finally {
            WorkspaceContextHolder.clearContext();
            WorkspaceElevationContext.clear();
            CurrentScmIdentityHolder.clear();
        }
    }

    private boolean hostWorkspaceStands(AccountPrincipal host, @Nullable Workspace workspace) {
        return workspace != null
                && workspace.getId().equals(host.verifiedWorkspaceId())
                && WorkspaceAdmission.serves(workspace)
                && workspaceMembershipRepository
                        .findByWorkspace_IdAndId_AccountId(workspace.getId(), host.accountId())
                        .filter(member -> member.getLeftAt() == null)
                        .isPresent();
    }

    private record MembershipResolution(Set<WorkspaceRole> roles, List<ActorProfile> actors) {
        static final MembershipResolution EMPTY = new MembershipResolution(Set.of(), List.of());
    }

    private MembershipResolution fetchUserRoles(Workspace workspace) {
        Long accountId = SecurityUtils.getCurrentAccountId().orElse(null);
        if (accountId == null) return MembershipResolution.EMPTY;
        var role = workspaceMembershipRepository
                .findByWorkspace_IdAndId_AccountId(workspace.getId(), accountId)
                .flatMap(WorkspaceAdmission::roleOf);
        if (role.isEmpty()) return MembershipResolution.EMPTY;
        return new MembershipResolution(Set.of(role.get()), currentAccountUsers.resolve());
    }

    private boolean handleSlugRedirect(
            HttpServletRequest request, HttpServletResponse response, String oldSlug, String remainingPath)
            throws IOException {
        var historyOpt = workspaceSlugHistoryRepository.findFirstByOldSlugOrderByChangedAtDesc(oldSlug);
        if (historyOpt.isEmpty()) {
            return false;
        }

        var history = historyOpt.get();
        MDC.put(
                StructuredLogKeys.WORKSPACE_ID,
                String.valueOf(history.getWorkspace().getId()));
        var workspace =
                workspaceRepository.findById(history.getWorkspace().getId()).orElse(null);

        if (workspace == null) {
            log.warn(
                    "Skipped slug redirect: reason=missingWorkspace, workspaceId={}",
                    history.getWorkspace().getId());
            return false;
        }

        // Avoid leaking workspace existence when the user lacks membership.
        // Checked across all of the account's linked identities (same union semantics as access
        // control).
        var accountId = SecurityUtils.getCurrentAccountId().orElse(null);
        boolean hasMembership = accountId != null
                && workspaceMembershipRepository
                        .findByWorkspace_IdAndId_AccountId(workspace.getId(), accountId)
                        .flatMap(WorkspaceAdmission::roleOf)
                        .isPresent();

        if (!hasMembership) {
            return false;
        }

        String newSlug = workspace.getWorkspaceSlug();
        // The path was decoded to match it, so it is encoded again for the header.
        String suffix = remainingPath == null ? "" : UriUtils.encodePath(remainingPath, StandardCharsets.UTF_8);
        String queryString = request.getQueryString();
        String location = ApiPath.of("/workspaces/" + newSlug + suffix);
        if (queryString != null && !queryString.isBlank()) {
            location += '?' + queryString;
        }

        log.debug("Redirecting workspace slug: workspaceId={}", workspace.getId());

        response.setStatus(HttpStatus.PERMANENT_REDIRECT.value());
        response.setHeader(HttpHeaders.LOCATION, location);
        response.setHeader(HttpHeaders.CACHE_CONTROL, "no-store");
        response.setContentLength(0);
        response.flushBuffer();
        return true;
    }

    /**
     * A refusal after the host guard. An editor host that loses its membership between the guard's read and the role
     * resolution's read still gets the body of an unknown workspace, never the body that the app reads (ADR 0175 rule 4).
     */
    private void sendNotFound(HttpServletResponse response, String slug, boolean host) throws IOException {
        if (host) {
            ProblemResponse.write(response, RefusalProblem.UNKNOWN_WORKSPACE.create());
            return;
        }
        sendWorkspaceNotFoundError(response, slug);
    }

    private void sendWorkspaceNotFoundError(HttpServletResponse response, String slug) throws IOException {
        ProblemDetail problem = ProblemDetail.forStatus(HttpStatus.NOT_FOUND);
        problem.setTitle("Resource not found");
        problem.setDetail(
                "We could not find the workspace “" + slug + "”. Check the address, or choose another workspace.");
        response.setStatus(HttpServletResponse.SC_NOT_FOUND);
        response.setContentType(MediaType.APPLICATION_PROBLEM_JSON_VALUE);
        response.getWriter().write(objectMapper.writeValueAsString(RequestReference.name(problem, response)));
    }

    private void sendWorkspaceSlugValidationError(HttpServletResponse response, String slug) throws IOException {
        ProblemDetail problem = ProblemDetail.forStatus(HttpStatus.BAD_REQUEST);
        problem.setTitle("Validation failed");
        problem.setDetail("The workspace slug is not valid: " + slug);
        problem.setProperty(
                "errors",
                Map.of(
                        "workspaceSlug",
                        List.of("The workspace path must contain a lowercase slug with at most 64 characters.")));
        response.setStatus(HttpServletResponse.SC_BAD_REQUEST);
        response.setContentType(MediaType.APPLICATION_PROBLEM_JSON_VALUE);
        response.getWriter().write(objectMapper.writeValueAsString(RequestReference.name(problem, response)));
    }

    private void sendWorkspaceUnauthorizedError(HttpServletResponse response, String slug) throws IOException {
        ProblemDetail problem = ProblemDetail.forStatus(HttpStatus.UNAUTHORIZED);
        problem.setTitle("Authentication required");
        problem.setDetail("To access workspace " + slug + ", you must sign in.");
        response.setStatus(HttpServletResponse.SC_UNAUTHORIZED);
        response.setContentType(MediaType.APPLICATION_PROBLEM_JSON_VALUE);
        response.getWriter().write(objectMapper.writeValueAsString(RequestReference.name(problem, response)));
    }

    private String extractInvalidSlug(String path) {
        String remainder = path.substring("/workspaces/".length());
        int slashIndex = remainder.indexOf('/');
        if (slashIndex >= 0) {
            remainder = remainder.substring(0, slashIndex);
        }
        return remainder;
    }
}

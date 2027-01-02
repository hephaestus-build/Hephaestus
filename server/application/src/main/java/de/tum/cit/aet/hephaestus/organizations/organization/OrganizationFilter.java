package de.tum.cit.aet.hephaestus.organizations.organization;

import de.tum.cit.aet.hephaestus.accounts.signin.auth.PasskeySignInPaths;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import de.tum.cit.aet.hephaestus.platform.tenancy.OrganizationContext;
import de.tum.cit.aet.hephaestus.platform.web.ApiPath;
import de.tum.cit.aet.hephaestus.platform.web.RequestReference;
import jakarta.servlet.FilterChain;
import jakarta.servlet.RequestDispatcher;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import java.io.IOException;
import java.util.Locale;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.context.annotation.Profile;
import org.springframework.core.Ordered;
import org.springframework.core.annotation.Order;
import org.springframework.dao.DataAccessException;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ProblemDetail;
import org.springframework.security.web.servlet.util.matcher.PathPatternRequestMatcher;
import org.springframework.security.web.util.matcher.RequestMatcher;
import org.springframework.stereotype.Component;
import org.springframework.web.filter.OncePerRequestFilter;
import tools.jackson.databind.ObjectMapper;

@Component
@Profile("!specs & !cds-training")
@ConditionalOnServerRole
@Order(Ordered.HIGHEST_PRECEDENCE + 20)
class OrganizationFilter extends OncePerRequestFilter {
    private final OrganizationDirectory directory;
    private final ObjectMapper objectMapper;
    private final RequestMatcher webhooks;
    private static final PathPatternRequestMatcher RUNTIME =
            PathPatternRequestMatcher.withDefaults().matcher("/internal/runtime/*");

    OrganizationFilter(
            OrganizationDirectory directory,
            ObjectMapper objectMapper,
            @Qualifier("webhookAddresses") RequestMatcher webhooks) {
        this.directory = directory;
        this.objectMapper = objectMapper;
        this.webhooks = webhooks;
    }

    /** Disallow workspace and admin work before any request can bind the customer. */
    private static boolean privacyRequest(HttpServletRequest request) {
        var path = ApiPath.relative(request);
        if (path == null) return false;
        return switch (request.getMethod()) {
            case "GET" ->
                switch (path) {
                    case "/user", "/user/person-data-deliveries", "/identity-providers" -> true;
                    case "/auth/login" ->
                        request.getParameter("mode") == null || "login".equals(request.getParameter("mode"));
                    default ->
                        path.matches("/user/exports/[0-9]+(/download)?")
                                || path.matches("/user/person-data-deliveries/[a-fA-F0-9-]{36}/download")
                                || path.matches("/(oauth2/authorization|login/oauth2/code)/[^/]+");
                };
            case "POST" ->
                switch (path) {
                    case "/auth/refresh",
                            "/auth/logout",
                            PasskeySignInPaths.OPTIONS,
                            PasskeySignInPaths.SIGN_IN,
                            "/user/exports",
                            "/user/passkeys/verification-options",
                            "/user/passkeys/verification" -> true;
                    default -> false;
                };
            case "DELETE" -> "/user".equals(path);
            default -> false;
        };
    }

    @Override
    protected boolean shouldNotFilter(HttpServletRequest request) {
        // The separate runtime connector authenticates the caller before resolving the workspace or draft.
        // The webhook pipeline checks the signature first, so a refused delivery asks the database nothing.
        // A refusal by the connector reaches the error page under another address.
        return RUNTIME.matches(request)
                || webhooks.matches(request)
                || (request.getAttribute(RequestDispatcher.ERROR_REQUEST_URI) instanceof String refused
                        && refused.startsWith("/internal/runtime/"));
    }

    @Override
    protected boolean shouldNotFilterAsyncDispatch() {
        return false;
    }

    @Override
    protected boolean shouldNotFilterErrorDispatch() {
        return false;
    }

    @Override
    protected void doFilterInternal(HttpServletRequest request, HttpServletResponse response, FilterChain chain)
            throws ServletException, IOException {
        String host = request.getServerName().toLowerCase(Locale.ROOT);
        OrganizationContext organization;
        try {
            organization = OrganizationContext.validHost(host)
                    ? directory.forRequest(host).orElse(null)
                    : null;
        } catch (DataAccessException failure) {
            problem(
                    response,
                    HttpStatus.SERVICE_UNAVAILABLE,
                    "Could not check the organization address. Try again later.");
            return;
        }
        if (organization == null || (organization.suspended() && !privacyRequest(request))) {
            problem(response, HttpStatus.NOT_FOUND, "Check the address and try again.");
            return;
        }
        try {
            organization.bind().call(() -> {
                chain.doFilter(request, response);
                return null;
            });
        } catch (IOException | ServletException | RuntimeException error) {
            throw error;
        } catch (Exception error) {
            throw new ServletException(error);
        }
    }

    private void problem(HttpServletResponse response, HttpStatus status, String detail) throws IOException {
        var problem = ProblemDetail.forStatusAndDetail(status, detail);
        response.setStatus(status.value());
        response.setContentType(MediaType.APPLICATION_PROBLEM_JSON_VALUE);
        response.getWriter().write(objectMapper.writeValueAsString(RequestReference.name(problem, response)));
    }
}

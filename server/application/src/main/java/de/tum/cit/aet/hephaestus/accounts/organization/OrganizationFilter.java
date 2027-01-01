package de.tum.cit.aet.hephaestus.accounts.organization;

import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import de.tum.cit.aet.hephaestus.platform.tenancy.OrganizationContext;
import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import java.io.IOException;
import java.util.Locale;
import lombok.RequiredArgsConstructor;
import org.springframework.context.annotation.Profile;
import org.springframework.core.Ordered;
import org.springframework.core.annotation.Order;
import org.springframework.security.web.servlet.util.matcher.PathPatternRequestMatcher;
import org.springframework.stereotype.Component;
import org.springframework.web.filter.OncePerRequestFilter;

@Component
@Profile("!specs & !cds-training")
@ConditionalOnServerRole
@Order(Ordered.HIGHEST_PRECEDENCE + 20)
@RequiredArgsConstructor
class OrganizationFilter extends OncePerRequestFilter {
    private final OrganizationDirectory directory;
    private static final PathPatternRequestMatcher RUNTIME =
            PathPatternRequestMatcher.withDefaults().matcher("/internal/runtime/*");

    @Override
    protected boolean shouldNotFilter(HttpServletRequest request) {
        // The separate runtime connector authenticates the caller before resolving the workspace or draft.
        return RUNTIME.matches(request);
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
        var organization =
                OrganizationContext.validHost(host) ? directory.active(host).orElse(null) : null;
        if (organization == null) {
            response.setStatus(HttpServletResponse.SC_NOT_FOUND);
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
}

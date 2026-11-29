package de.tum.cit.aet.hephaestus.workspace;

import de.tum.cit.aet.hephaestus.core.PublicWorkspaceHostProperties;
import de.tum.cit.aet.hephaestus.core.WorkspaceAddresses;
import de.tum.cit.aet.hephaestus.core.runtime.ConditionalOnServerRole;
import de.tum.cit.aet.hephaestus.core.security.SecurityHeaders;
import de.tum.cit.aet.hephaestus.workspace.validation.WorkspaceSlugValidator;
import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import java.io.IOException;
import java.util.Locale;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.autoconfigure.condition.ConditionalOnBooleanProperty;
import org.springframework.boot.web.servlet.FilterRegistrationBean;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.core.Ordered;
import org.springframework.http.HttpHeaders;
import org.springframework.web.filter.OncePerRequestFilter;

/**
 * The rules of public workspace hosts (ADR 0155), decided before any other filter and without a lookup of a workspace
 * or its membership. The signed-in web app and the API run only on the instance host, so a workspace host sets no
 * cookie and serves nothing of its own. Each answer carries the header set of every other response
 * ({@link SecurityHeaders}):
 *
 * <ul>
 *   <li>A host under the base domain whose label no workspace can have is not found.</li>
 *   <li>A read of any path moves permanently to {@code <instance>/w/<slug>/<path>?<query>}, so a private workspace
 *       and an unknown slug answer alike.</li>
 *   <li>Another method is not found: a 308 keeps the method and body, so it would replay a write on another
 *       origin.</li>
 * </ul>
 */
@Configuration(proxyBeanMethods = false)
@ConditionalOnServerRole
@ConditionalOnBooleanProperty("hephaestus.workspace.public-hosts.enabled")
class WorkspaceHostGuardConfiguration {

    @Bean
    FilterRegistrationBean<OncePerRequestFilter> workspaceHostGuardFilter(
            PublicWorkspaceHostProperties properties,
            @Value("${hephaestus.webapp.url}") String webappUrl,
            SecurityHeaders securityHeaders) {
        var registration = new FilterRegistrationBean<OncePerRequestFilter>(
                new Filter(properties.baseDomain(), webappUrl, securityHeaders));
        registration.setOrder(Ordered.HIGHEST_PRECEDENCE);
        return registration;
    }

    static final class Filter extends OncePerRequestFilter {

        private final String baseDomain;
        private final String webappUrl;
        private final SecurityHeaders securityHeaders;

        Filter(String baseDomain, String webappUrl, SecurityHeaders securityHeaders) {
            // Another web app host could be a workspace host itself, and its redirect would loop.
            if (!webappUrl.equals("https://" + baseDomain)) {
                throw new IllegalArgumentException(
                        "The webapp URL must be https://<base domain> when public workspace hosts are on.");
            }
            this.baseDomain = baseDomain;
            this.webappUrl = webappUrl;
            this.securityHeaders = securityHeaders;
        }

        @Override
        protected void doFilterInternal(HttpServletRequest request, HttpServletResponse response, FilterChain chain)
                throws ServletException, IOException {
            String host = request.getServerName().toLowerCase(Locale.ROOT);
            if (!host.endsWith("." + baseDomain)) {
                chain.doFilter(request, response);
                return;
            }
            String label = host.substring(0, host.length() - baseDomain.length() - 1);
            securityHeaders.write(request, response);
            boolean read = "GET".equals(request.getMethod()) || "HEAD".equals(request.getMethod());
            if (!read || !WorkspaceSlugValidator.isAssignable(label)) {
                response.sendError(HttpServletResponse.SC_NOT_FOUND);
                return;
            }
            // The raw path keeps its encoding.
            String path =
                    request.getRequestURI().substring(request.getContextPath().length());
            String query = request.getQueryString() == null ? "" : "?" + request.getQueryString();
            response.setStatus(HttpServletResponse.SC_PERMANENT_REDIRECT);
            response.setHeader(HttpHeaders.CACHE_CONTROL, "no-store");
            response.setHeader(
                    HttpHeaders.LOCATION,
                    WorkspaceAddresses.of(webappUrl, label) + (path.equals("/") ? "" : path) + query);
        }
    }
}

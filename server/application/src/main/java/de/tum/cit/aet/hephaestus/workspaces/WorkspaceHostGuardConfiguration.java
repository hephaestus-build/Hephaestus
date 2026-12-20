package de.tum.cit.aet.hephaestus.workspaces;

import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import de.tum.cit.aet.hephaestus.platform.security.SecurityHeaders;
import de.tum.cit.aet.hephaestus.workspaces.addresses.PublicWorkspaceHostProperties;
import de.tum.cit.aet.hephaestus.workspaces.addresses.WorkspaceAddresses;
import de.tum.cit.aet.hephaestus.workspaces.validation.WorkspaceSlugValidator;
import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import java.io.IOException;
import java.net.URI;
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
            @Value("${hephaestus.auth.issuer}") URI issuer,
            SecurityHeaders securityHeaders) {
        var registration = new FilterRegistrationBean<OncePerRequestFilter>(
                new Filter(properties.baseDomain(), webappUrl, issuer, securityHeaders));
        registration.setOrder(Ordered.HIGHEST_PRECEDENCE);
        return registration;
    }

    static final class Filter extends OncePerRequestFilter {

        private final String baseDomain;
        private final String webappUrl;
        private final SecurityHeaders securityHeaders;

        Filter(String baseDomain, String webappUrl, URI issuer, SecurityHeaders securityHeaders) {
            // Another web app or API host could be a workspace host itself: its reads would move away and its writes
            // would be not found.
            if (!webappUrl.equals("https://" + baseDomain)) {
                throw new IllegalArgumentException(
                        "The webapp URL must be https://<base domain> when public workspace hosts are on.");
            }
            if (!("https".equals(issuer.getScheme())
                    && baseDomain.equals(issuer.getHost())
                    && (issuer.getPort() == -1 || issuer.getPort() == 443))) {
                throw new IllegalArgumentException(
                        "The auth issuer must be https://<base domain> when public workspace hosts are on.");
            }
            this.baseDomain = baseDomain;
            this.webappUrl = webappUrl;
            this.securityHeaders = securityHeaders;
        }

        @Override
        protected void doFilterInternal(HttpServletRequest request, HttpServletResponse response, FilterChain chain)
                throws ServletException, IOException {
            // A fully qualified name with its root dot names the same host.
            String host = request.getServerName().toLowerCase(Locale.ROOT).replaceFirst("\\.$", "");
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

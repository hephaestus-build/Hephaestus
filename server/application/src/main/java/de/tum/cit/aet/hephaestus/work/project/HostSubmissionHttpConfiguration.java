package de.tum.cit.aet.hephaestus.work.project;

import de.tum.cit.aet.hephaestus.core.runtime.ConditionalOnServerRole;
import de.tum.cit.aet.hephaestus.core.web.ApiPath;
import de.tum.cit.aet.hephaestus.core.web.PayloadSizeFilter;
import de.tum.cit.aet.hephaestus.work.integration.core.spi.SnapshotRefusal;
import de.tum.cit.aet.hephaestus.work.integration.core.spi.TeamSubmissionRefusedException;
import de.tum.cit.aet.hephaestus.workspaces.context.WorkspaceContextFilter;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import java.io.IOException;
import java.util.regex.Pattern;
import org.springframework.boot.web.servlet.FilterRegistrationBean;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.http.HttpStatus;
import org.springframework.http.ProblemDetail;

/**
 * An editor host's preview and submission are bounded before anything reads them, because the session's rate limit
 * counts requests and not bytes. A body over the limit is refused as a document that is too large, as the controller
 * refuses a document over its limit.
 */
@Configuration(proxyBeanMethods = false)
@ConditionalOnServerRole
class HostSubmissionHttpConfiguration {

    /** The largest document as base64, with room for the title, the note and the other fields. */
    static final long MAX_BODY_BYTES = HostSubmissionController.MAX_BASE64_LENGTH + 128 * 1024;

    private static final Pattern ROUTES = Pattern.compile("/workspaces/[^/]+/host/teams/[^/]+/(previews|submissions)");

    /**
     * Runs after the workspace filter, so the session, its team, the rate limit and the host CORS headers apply first
     * and a plugin can read the refusal.
     */
    @Bean
    FilterRegistrationBean<PayloadSizeFilter> hostSubmissionPayloadSizeFilter() {
        PayloadSizeFilter filter = new PayloadSizeFilter(MAX_BODY_BYTES) {
            @Override
            protected boolean shouldNotFilter(HttpServletRequest request) {
                String path = ApiPath.relative(request);
                return !"POST".equals(request.getMethod())
                        || path == null
                        || !ROUTES.matcher(path).matches();
            }

            @Override
            protected void refuse(HttpServletResponse response, ProblemDetail problem) throws IOException {
                super.refuse(
                        response,
                        problem.getStatus() == HttpStatus.CONTENT_TOO_LARGE.value()
                                ? new TeamSubmissionRefusedException(SnapshotRefusal.TOO_LARGE).getBody()
                                : problem);
            }
        };
        FilterRegistrationBean<PayloadSizeFilter> registration = new FilterRegistrationBean<>(filter);
        registration.addUrlPatterns(ApiPath.of("/workspaces/*"));
        registration.setOrder(WorkspaceContextFilter.ORDER + 1);
        return registration;
    }
}

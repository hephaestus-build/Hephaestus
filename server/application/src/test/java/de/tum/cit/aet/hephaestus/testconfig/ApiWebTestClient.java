package de.tum.cit.aet.hephaestus.testconfig;

import de.tum.cit.aet.hephaestus.accounts.sessions.auth.AuthProperties;
import de.tum.cit.aet.hephaestus.platform.web.ApiPath;
import java.nio.file.Path;
import java.util.List;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.boot.test.http.server.LocalTestWebServer;
import org.springframework.boot.webtestclient.autoconfigure.WebTestClientBuilderCustomizer;
import org.springframework.context.ApplicationContext;
import org.springframework.context.annotation.Bean;
import org.springframework.http.HttpHeaders;
import tools.jackson.dataformat.yaml.YAMLMapper;

/**
 * Request tests address API routes relative to {@link ApiPath#PREFIX}, as the generated clients do with the OpenAPI
 * {@code servers} entry. A route outside the API, such as {@code /webhooks/github}, uses {@link #root}.
 *
 * <p>Each answer of a {@linkplain #COMPARED compared} route must match {@code server/openapi.yaml}, or the request fails.
 */
@TestConfiguration(proxyBeanMethods = false)
public class ApiWebTestClient {

    /**
     * The areas whose answers are compared with the specification. An area is compared as a whole.
     * {@link ComparedRoutesIntegrationTest} fails for a route of Connections that none of them contains.
     */
    private static final List<String> COMPARED = List.of(
            // Connections
            "/workspaces/{workspaceSlug}/connections/**",
            "/workspaces/{workspaceSlug}/notices",
            "/workspaces/{workspaceSlug}/integration-apps/**",
            "/oauth/callback/{kind}",
            "/admin/settings/public-address/**",
            "/admin/provider-resource-cleanup/**",
            "/workspaces/{workspaceSlug}/failed-events/**",
            "/workspaces/{workspaceSlug}/integration-apps/**",
            "/admin/person-data/erased-namespaces",
            "/workspaces/{workspaceSlug}/setup",
            // Connecting a tool, and what it covers
            "/workspaces",
            "/tools",
            "/workspaces/gitlab/**",
            "/github-installations/**",
            "/workspaces/{workspaceSlug}/outline/**",
            "/workspaces/{workspaceSlug}/slack/**",
            "/user/slack/preferences");

    /** One for all test contexts of the JVM, because it reads the whole specification. */
    static final AnswerComparison COMPARISON =
            new AnswerComparison(new YAMLMapper().readTree(Path.of("..", "openapi.yaml")), COMPARED);

    @Bean
    WebTestClientBuilderCustomizer apiBaseUri(ApplicationContext context, AuthProperties auth) {
        return builder -> builder.uriBuilderFactory(LocalTestWebServer.obtain(context)
                        .withPath(ApiPath.PREFIX)
                        .uriBuilderFactory())
                .defaultHeader(HttpHeaders.HOST, auth.issuer().getHost())
                .filter(COMPARISON);
    }

    /** The server's origin, for a request to a route outside the API. */
    public static String root(ApplicationContext context, String path) {
        return LocalTestWebServer.obtain(context).uri(path);
    }
}

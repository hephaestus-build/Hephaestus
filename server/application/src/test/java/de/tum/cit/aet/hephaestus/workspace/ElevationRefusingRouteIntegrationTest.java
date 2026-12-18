package de.tum.cit.aet.hephaestus.workspace;

import static org.assertj.core.api.Assertions.assertThat;

import de.tum.cit.aet.hephaestus.core.auth.audit.AuthEvent;
import de.tum.cit.aet.hephaestus.core.auth.audit.AuthEventRepository;
import de.tum.cit.aet.hephaestus.core.web.ApiPath;
import de.tum.cit.aet.hephaestus.practices.review.TeamReviewController;
import de.tum.cit.aet.hephaestus.project.TeamProjectReadController;
import de.tum.cit.aet.hephaestus.testconfig.TestAuthUtils;
import de.tum.cit.aet.hephaestus.testconfig.WorkspaceEchoControllers.WorkspaceContextSnapshot;
import de.tum.cit.aet.hephaestus.testconfig.WorkspaceTestFixtures;
import java.lang.reflect.AnnotatedElement;
import java.time.Instant;
import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.Objects;
import java.util.Set;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.core.annotation.MergedAnnotation;
import org.springframework.core.annotation.MergedAnnotations;
import org.springframework.http.HttpMethod;
import org.springframework.http.MediaType;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.test.web.reactive.server.WebTestClient;
import org.springframework.web.bind.annotation.RequestMethod;
import org.springframework.web.method.HandlerMethod;
import org.springframework.web.servlet.mvc.method.annotation.RequestMappingHandlerMapping;

/**
 * A route that reads the caller's own membership refuses instance-admin elevation. An instance admin who is not a
 * member gets the answer that every other non-member gets, the workspace's 404, and the request neither asks for a
 * passkey nor records an elevation (#6147).
 */
class ElevationRefusingRouteIntegrationTest extends AbstractWorkspaceIntegrationTest {

    @Autowired
    private WebTestClient webTestClient;

    @Autowired
    private WorkspaceRepository workspaces;

    @Autowired
    private AuthEventRepository authEvents;

    @Autowired
    @Qualifier("requestMappingHandlerMapping")
    private RequestMappingHandlerMapping handlerMapping;

    private long adminId;

    @BeforeEach
    void provision() {
        adminId = Objects.requireNonNull(persistInstanceAdmin("Instance admin").getId());
    }

    @ParameterizedTest(name = "admin passkey required: {0}")
    @ValueSource(booleans = {false, true})
    void shouldAnswerNotFoundAndRecordNoElevationOnEveryRouteThatRefusesElevation(boolean passkeyRequired) {
        var workspace = WorkspaceTestFixtures.activeWorkspace("refusing-routes-" + passkeyRequired);
        workspace.setAdminPasskeyRequired(passkeyRequired);
        String slug = workspaces.saveAndFlush(workspace).getWorkspaceSlug();
        String csrf = TestAuthUtils.fetchCsrfToken(webTestClient);

        var answered = new ArrayList<String>();
        for (var route : refusingRoutes()) {
            var request = webTestClient
                    .method(route.method())
                    .uri(route.path().replace("{workspaceSlug}", slug))
                    .headers(headers -> headers.setBearerAuth("mock-jwt-admin-" + adminId))
                    .headers(TestAuthUtils.withCsrf(csrf));
            var exchange = HttpMethod.GET.equals(route.method()) || HttpMethod.DELETE.equals(route.method())
                    ? request.exchange()
                    : request.contentType(MediaType.APPLICATION_JSON)
                            .bodyValue("{}")
                            .exchange();
            int status =
                    exchange.expectBody(Void.class).returnResult().getStatus().value();
            if (status != 404) {
                answered.add(route.method() + " " + route.path() + " -> " + status);
            }
        }

        assertThat(answered)
                .as("routes that refuse elevation and did not answer like for a non-member")
                .isEmpty();
        assertThat(authEvents.findByAccountSince(adminId, Instant.EPOCH))
                .as("auth events of the instance admin")
                .isEmpty();
    }

    /** The same admin is still elevated on a route that accepts elevation, so the refusal above is the route's. */
    @Test
    void shouldStillElevateTheInstanceAdminOnARouteThatAcceptsElevation() {
        String slug = workspaces
                .saveAndFlush(WorkspaceTestFixtures.activeWorkspace("accepting-route"))
                .getWorkspaceSlug();

        var snapshot = webTestClient
                .get()
                .uri("/workspaces/{slug}/context-echo", slug)
                .headers(headers -> headers.setBearerAuth("mock-jwt-admin-" + adminId))
                .exchange()
                .expectStatus()
                .isOk()
                .expectBody(WorkspaceContextSnapshot.class)
                .returnResult()
                .getResponseBody();

        assertThat(snapshot).isNotNull();
        assertThat(snapshot.roles()).containsExactly("ADMIN");
        assertThat(authEvents.findByAccountSince(adminId, Instant.EPOCH))
                .anyMatch(event -> event.getEventType() == AuthEvent.EventType.WORKSPACE_ELEVATION);
    }

    private record Route(HttpMethod method, String path) {}

    /**
     * Every annotation-mapped workspace route whose authorization, as Spring Security reads it (the method's own
     * {@code @PreAuthorize}, else its class's), reads the caller's own membership. Other path variables are filled in.
     */
    private Set<Route> refusingRoutes() {
        var routes = new LinkedHashSet<Route>();
        var classes = new LinkedHashSet<Class<?>>();
        handlerMapping.getHandlerMethods().forEach((info, handler) -> {
            var patterns = info.getPathPatternsCondition();
            if (patterns == null || !refusesElevation(handler)) {
                return;
            }
            Set<RequestMethod> methods = info.getMethodsCondition().getMethods();
            for (String pattern : patterns.getPatternValues()) {
                if (!pattern.startsWith(ApiPath.PREFIX + "/workspaces/{workspaceSlug}")) {
                    continue;
                }
                classes.add(handler.getBeanType());
                String path = pattern.substring(ApiPath.PREFIX.length())
                        .replaceAll("\\{(?!workspaceSlug})[^}]*}", "1")
                        .replace("**", "x");
                if (methods.isEmpty()) {
                    routes.add(new Route(HttpMethod.GET, path));
                }
                methods.stream()
                        .filter(method -> method != RequestMethod.OPTIONS)
                        .forEach(method -> routes.add(new Route(HttpMethod.valueOf(method.name()), path)));
            }
        });
        assertThat(classes)
                .as("controllers that refuse elevation")
                .contains(TeamReviewController.class, TeamProjectReadController.class);
        return routes;
    }

    private static boolean refusesElevation(HandlerMethod handler) {
        String expression = expression(handler.getMethod());
        if (expression == null) expression = expression(handler.getBeanType());
        return "@workspaceSecure.isMemberWithoutElevation()".equals(expression);
    }

    private static @Nullable String expression(AnnotatedElement element) {
        MergedAnnotation<PreAuthorize> annotation = MergedAnnotations.from(
                        element, MergedAnnotations.SearchStrategy.TYPE_HIERARCHY)
                .get(PreAuthorize.class);
        return annotation.isPresent() ? annotation.getString("value") : null;
    }
}

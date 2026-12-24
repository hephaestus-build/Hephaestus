package de.tum.cit.aet.hephaestus.workspaces;

import static org.assertj.core.api.Assertions.assertThat;

import de.tum.cit.aet.hephaestus.accounts.auth.audit.AuthEvent;
import de.tum.cit.aet.hephaestus.accounts.auth.audit.AuthEventRepository;
import de.tum.cit.aet.hephaestus.platform.web.ApiPath;
import de.tum.cit.aet.hephaestus.platform.web.RequestReference;
import de.tum.cit.aet.hephaestus.reviews.review.TeamReviewController;
import de.tum.cit.aet.hephaestus.testconfig.TestAuthUtils;
import de.tum.cit.aet.hephaestus.testconfig.Unique;
import de.tum.cit.aet.hephaestus.testconfig.WorkspaceEchoControllers.WorkspaceContextSnapshot;
import de.tum.cit.aet.hephaestus.testconfig.WorkspaceTestFixtures;
import de.tum.cit.aet.hephaestus.workspaces.project.TeamProjectReadController;
import java.lang.reflect.AnnotatedElement;
import java.time.Instant;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.TreeMap;
import java.util.function.Function;
import java.util.stream.Stream;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.core.ParameterizedTypeReference;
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

    /** No workspace has this slug, so its answer is the 404 that every non-member gets. */
    private static final String UNKNOWN_SLUG = "no-such-workspace";

    private static final ParameterizedTypeReference<Map<String, Object>> PROBLEM =
            new ParameterizedTypeReference<>() {};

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
        var workspace = WorkspaceTestFixtures.activeWorkspace(Unique.name("refusing-routes"));
        workspace.setAdminPasskeyRequired(passkeyRequired);
        String slug = workspaces.saveAndFlush(workspace).getWorkspaceSlug();
        String csrf = TestAuthUtils.fetchCsrfToken(webTestClient);

        var answered = new ArrayList<String>();
        for (var route : refusingRoutes()) {
            compareWithAnUnknownWorkspace(
                    route.method() + " " + route.path(),
                    workspaceSlug -> {
                        var request = webTestClient
                                .method(route.method())
                                .uri(route.path().replace("{workspaceSlug}", workspaceSlug));
                        return HttpMethod.GET.equals(route.method()) || HttpMethod.DELETE.equals(route.method())
                                ? request
                                : request.contentType(MediaType.APPLICATION_JSON)
                                        .bodyValue("{}");
                    },
                    slug,
                    csrf,
                    answered);
        }

        assertThat(answered)
                .as("routes that refuse elevation and did not answer like for a non-member")
                .isEmpty();
        assertThat(authEvents.findByAccountSince(adminId, Instant.EPOCH))
                .as("auth events of the instance admin")
                .isEmpty();
    }

    /**
     * A request that no route of such a path takes, for its method or its media type, answers the same: the dispatcher
     * would refuse it anyway, and it must not elevate first.
     */
    @ParameterizedTest(name = "admin passkey required: {0}")
    @ValueSource(booleans = {false, true})
    void shouldAnswerNotFoundAndRecordNoElevationForAnUnmatchedRequestToAPathThatRefusesElevation(
            boolean passkeyRequired) {
        var workspace = WorkspaceTestFixtures.activeWorkspace(Unique.name("refusing-paths"));
        workspace.setAdminPasskeyRequired(passkeyRequired);
        String slug = workspaces.saveAndFlush(workspace).getWorkspaceSlug();
        String csrf = TestAuthUtils.fetchCsrfToken(webTestClient);

        var answered = new ArrayList<String>();
        refusingOnlyPaths().forEach((path, mapped) -> {
            var unmapped = Stream.of(
                            HttpMethod.PATCH, HttpMethod.PUT, HttpMethod.DELETE, HttpMethod.POST, HttpMethod.GET)
                    .filter(method -> !mapped.contains(method))
                    .findFirst()
                    .orElseThrow();
            var requests = new LinkedHashMap<String, Function<String, WebTestClient.RequestHeadersSpec<?>>>();
            requests.put(
                    unmapped + " " + path,
                    workspaceSlug -> webTestClient
                            .method(unmapped)
                            .uri(path.replace("{workspaceSlug}", workspaceSlug))
                            .contentType(MediaType.APPLICATION_JSON)
                            .bodyValue("{}"));
            requests.put(
                    "OPTIONS " + path,
                    workspaceSlug -> webTestClient.options().uri(path.replace("{workspaceSlug}", workspaceSlug)));
            if (mapped.contains(HttpMethod.GET)) {
                requests.put(
                        "GET " + path + " accepting XML",
                        workspaceSlug -> webTestClient
                                .get()
                                .uri(path.replace("{workspaceSlug}", workspaceSlug))
                                .accept(MediaType.APPLICATION_XML));
            }
            requests.forEach((label, request) -> compareWithAnUnknownWorkspace(label, request, slug, csrf, answered));
        });

        assertThat(answered)
                .as("unmatched requests to paths that refuse elevation and did not answer like for a non-member")
                .isEmpty();
        assertThat(authEvents.findByAccountSince(adminId, Instant.EPOCH))
                .as("auth events of the instance admin")
                .isEmpty();
    }

    /** The same admin is still elevated on a route that accepts elevation, so the refusal above is the route's. */
    @Test
    void shouldStillElevateTheInstanceAdminOnARouteThatAcceptsElevation() {
        String slug = workspaces
                .saveAndFlush(WorkspaceTestFixtures.activeWorkspace(Unique.name("accepting-route")))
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

    private record Answer(int status, Map<String, Object> problem) {}

    /**
     * Notes the request when the admin's answer is not the 404 of a workspace that does not exist: the same status and
     * the same problem, apart from the slug it names and its request reference.
     */
    private void compareWithAnUnknownWorkspace(
            String label,
            Function<String, WebTestClient.RequestHeadersSpec<?>> request,
            String slug,
            String csrf,
            List<String> unlike) {
        Answer answer = answer(request.apply(slug), slug, csrf);
        Answer unknown = answer(request.apply(UNKNOWN_SLUG), UNKNOWN_SLUG, csrf);
        if (answer.status() != 404 || !answer.equals(unknown)) {
            unlike.add(label + " -> " + answer + ", unknown workspace -> " + unknown);
        }
    }

    private Answer answer(WebTestClient.RequestHeadersSpec<?> request, String slug, String csrf) {
        var result = request.headers(headers -> headers.setBearerAuth("mock-jwt-admin-" + adminId))
                .headers(TestAuthUtils.withCsrf(csrf))
                .exchange()
                .expectBody(PROBLEM)
                .returnResult();
        var problem = new TreeMap<String, Object>();
        Map<String, Object> body = result.getResponseBody();
        if (body != null) {
            problem.putAll(body);
        }
        problem.remove(RequestReference.PROPERTY);
        problem.computeIfPresent("detail", (key, detail) -> detail.toString().replace(slug, "{workspaceSlug}"));
        return new Answer(result.getStatus().value(), problem);
    }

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

    /**
     * Each workspace path whose every mapped route refuses elevation, with the methods mapped on it. A path that a
     * route accepting elevation shares is left out.
     */
    private Map<String, Set<HttpMethod>> refusingOnlyPaths() {
        var refusing = new TreeMap<String, Set<HttpMethod>>();
        var accepting = new HashSet<String>();
        handlerMapping.getHandlerMethods().forEach((info, handler) -> {
            var patterns = info.getPathPatternsCondition();
            if (patterns == null) {
                return;
            }
            for (String pattern : patterns.getPatternValues()) {
                if (!pattern.startsWith(ApiPath.PREFIX + "/workspaces/{workspaceSlug}")) {
                    continue;
                }
                String path = pattern.substring(ApiPath.PREFIX.length())
                        .replaceAll("\\{(?!workspaceSlug})[^}]*}", "1")
                        .replace("**", "x");
                if (!refusesElevation(handler)) {
                    accepting.add(path);
                    continue;
                }
                var methods = refusing.computeIfAbsent(path, any -> new HashSet<>());
                info.getMethodsCondition()
                        .getMethods()
                        .forEach(method -> methods.add(HttpMethod.valueOf(method.name())));
                if (info.getMethodsCondition().getMethods().isEmpty()) {
                    methods.add(HttpMethod.GET);
                }
            }
        });
        refusing.keySet().removeAll(accepting);
        assertThat(refusing).as("paths that only refuse elevation").isNotEmpty();
        return refusing;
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

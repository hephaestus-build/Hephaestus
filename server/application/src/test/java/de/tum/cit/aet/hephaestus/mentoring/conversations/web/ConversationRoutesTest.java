package de.tum.cit.aet.hephaestus.mentoring.conversations.web;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.clearInvocations;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.mockConstruction;
import static org.mockito.Mockito.mockingDetails;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.request;

import de.tum.cit.aet.hephaestus.accounts.sessions.web.AccountPrincipal;
import de.tum.cit.aet.hephaestus.context.queries.AdmittedWorkService;
import de.tum.cit.aet.hephaestus.mentoring.conversations.ConversationAgentProperties;
import de.tum.cit.aet.hephaestus.mentoring.sessions.ConversationController;
import de.tum.cit.aet.hephaestus.mentoring.sessions.PersonalSessionOperations;
import de.tum.cit.aet.hephaestus.organizations.workspaces.context.WorkspaceContext;
import de.tum.cit.aet.hephaestus.reviews.checks.spi.AssessmentPort;
import java.time.Clock;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;
import java.util.stream.Stream;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.mockito.invocation.Invocation;
import org.springframework.core.MethodParameter;
import org.springframework.http.HttpMethod;
import org.springframework.http.MediaType;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.web.bind.support.WebDataBinderFactory;
import org.springframework.web.context.request.NativeWebRequest;
import org.springframework.web.method.support.HandlerMethodArgumentResolver;
import org.springframework.web.method.support.ModelAndViewContainer;
import org.springframework.web.servlet.mvc.method.annotation.RequestMappingHandlerMapping;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;
import tools.jackson.databind.node.ObjectNode;

/** Each route of Hephaestus's pages, also one that a later change adds. */
@Tag("unit")
class ConversationRoutesTest {
    private static final long WORKSPACE = 11;
    private static final long PERSON = 7;
    /** One body that each route can read. */
    private static final String BODY = """
            {"requestId":"0b3f1f0e-52a5-4c0e-9f0e-5a3b8e6d1c11","text":"Words","status":"STOPPED","vote":"HELPFUL",
             "at":"2026-01-01T00:00:00Z","archived":true}
            """;

    private record Route(HttpMethod method, String path) {
        /** The path names a message or a turn, which can belong to another person. */
        boolean namesARecord() {
            return path.contains("{entryId}") || path.contains("{turnId}");
        }
    }

    private final JsonMapper json = new JsonMapper();
    private final PersonalSessionOperations operations = mock(PersonalSessionOperations.class);
    private final ConversationSubjects subjects = mock(ConversationSubjects.class);
    private final ConversationLinks links =
            new ConversationLinks(mock(AssessmentPort.class), mock(AdmittedWorkService.class));
    private final ConversationTimeline timeline = new ConversationTimeline(operations, json, subjects, links);
    private final ConversationStreams streams = mock(ConversationStreams.class);
    private final MockMvc mvc = MockMvcBuilders.standaloneSetup(
                    new ConversationMessagesController(
                            operations,
                            timeline,
                            streams,
                            new ConversationQuestions(
                                    operations,
                                    timeline,
                                    subjects,
                                    new ConversationAgentProperties(100),
                                    Clock.systemUTC())),
                    new ConversationController(operations, json))
            .setCustomArgumentResolvers(new SignedInWorkspace())
            .build();

    private static final class SignedInWorkspace implements HandlerMethodArgumentResolver {
        @Override
        public boolean supportsParameter(MethodParameter parameter) {
            return parameter.getParameterType() == WorkspaceContext.class;
        }

        @Override
        public Object resolveArgument(
                MethodParameter parameter,
                @Nullable ModelAndViewContainer container,
                NativeWebRequest request,
                @Nullable WebDataBinderFactory binders) {
            return new WorkspaceContext(WORKSPACE, "team", "Team", null, null, Set.of());
        }
    }

    @BeforeEach
    void signIn() {
        AccountPrincipal principal = mock();
        when(principal.sessionId()).thenReturn(UUID.randomUUID());
        when(principal.accountId()).thenReturn(PERSON);
        SecurityContextHolder.getContext()
                .setAuthentication(UsernamePasswordAuthenticationToken.authenticated(principal, null, List.of()));
        when(operations.input(anyString()))
                .thenAnswer(call -> json.createObjectNode().put("kind", call.<String>getArgument(0)));
        when(operations.said(anyLong(), any(), any(), any(), any(), any())).thenCallRealMethod();
        when(operations.inspect(anyLong(), any())).thenAnswer(call -> inThisSession(call.getArgument(1)));
    }

    @AfterEach
    void signOut() {
        SecurityContextHolder.clearContext();
    }

    /** What the person's own session answers. It holds none of the records that a request names. */
    private JsonNode inThisSession(ObjectNode query) {
        return switch (query.path("section").asString(query.path("op").asString())) {
            case "snapshot", "page" -> json.readTree("""
                        {"scopeEpoch":1,"position":1,"threads":[],"latestSeq":0,"activeTurns":[],"content":[]}
                        """);
            case "search" -> json.readTree("{\"omitted\":[],\"matches\":[]}");
            case "conversations", "activity", "notes" -> json.createArrayNode();
            default -> json.nullNode();
        };
    }

    private List<Route> routes() {
        var mappings = Objects.requireNonNull(mvc.getDispatcherServlet().getHandlerMappings()).stream()
                .flatMap(mapping -> mapping instanceof RequestMappingHandlerMapping found
                        ? found.getHandlerMethods().keySet().stream()
                        : Stream.empty())
                .toList();
        var routes = new ArrayList<Route>();
        for (var mapping : mappings)
            for (var method : mapping.getMethodsCondition().getMethods())
                for (var path : mapping.getPatternValues()) routes.add(new Route(method.asHttpMethod(), path));
        return routes;
    }

    private int status(Route route) throws Exception {
        clearInvocations(operations);
        return mvc.perform(request(route.method(), route.path().replaceAll("\\{\\w+}", "{id}"), UUID.randomUUID())
                        .param("requestId", UUID.randomUUID().toString())
                        .param("query", "words")
                        .param("expectedRevision", "1")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(BODY))
                .andReturn()
                .getResponse()
                .getStatus();
    }

    /** The calls that reach a session. */
    private List<Invocation> calls() {
        return mockingDetails(operations).getInvocations().stream()
                .filter(call -> Set.of("inspect", "change", "submit")
                        .contains(call.getMethod().getName()))
                .toList();
    }

    @Test
    void shouldReachOnlyTheSessionOfTheSignedInPersonOnEachRoute() throws Exception {
        // The stream writes to the socket of Tomcat, which a mock request does not have.
        try (var _ = mockConstruction(ConversationEventEmitter.class)) {
            for (var route : routes()) {
                status(route);
                assertThat(calls()).as("%s", route).isNotEmpty().allSatisfy(call -> {
                    assertThat(call.<Long>getArgument(0)).isEqualTo(WORKSPACE);
                    if (call.getMethod().getParameterTypes()[1] == long.class)
                        assertThat(call.<Long>getArgument(1)).isEqualTo(PERSON);
                });
            }
        }
        verify(streams).open(eq(WORKSPACE), eq(PERSON), any(), any(), any());
    }

    @Test
    void shouldChangeNothingAndAnswerNotFoundForARecordThatIsNotInTheOwnSession() throws Exception {
        var named = routes().stream().filter(Route::namesARecord).toList();
        assertThat(named).hasSizeGreaterThan(3);
        for (var route : named) {
            assertThat(status(route)).as("%s", route).isEqualTo(404);
            assertThat(calls())
                    .as("%s", route)
                    .allSatisfy(call -> assertThat(call.getMethod().getName()).isEqualTo("inspect"));
        }
    }
}

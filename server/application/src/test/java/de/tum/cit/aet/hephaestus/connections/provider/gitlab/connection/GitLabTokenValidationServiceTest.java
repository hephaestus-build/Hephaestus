package de.tum.cit.aet.hephaestus.connections.provider.gitlab.connection;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.assertj.core.api.Assertions.catchThrowable;
import static org.assertj.core.api.Assertions.tuple;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyMap;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.lenient;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.spy;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import de.tum.cit.aet.hephaestus.accounts.identity.spi.IntegrationKind;
import de.tum.cit.aet.hephaestus.connections.provider.gitlab.connection.SelectedRepositoryVerifier.Account;
import de.tum.cit.aet.hephaestus.connections.provider.gitlab.connection.SelectedRepositoryVerifier.SelectedRepository;
import de.tum.cit.aet.hephaestus.platform.security.ScmEgressProperties;
import de.tum.cit.aet.hephaestus.platform.security.ScmServerEndpointPolicy;
import de.tum.cit.aet.hephaestus.platform.web.CursorPageDTO;
import de.tum.cit.aet.hephaestus.testconfig.BaseUnitTest;
import de.tum.cit.aet.hephaestus.workspaces.dto.GitLabGroupDTO;
import de.tum.cit.aet.hephaestus.workspaces.dto.GitLabProjectDTO;
import de.tum.cit.aet.hephaestus.workspaces.dto.GitLabTokenValidationResponseDTO;
import de.tum.cit.aet.hephaestus.workspaces.spi.WorkspaceProviderAvailability;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.concurrent.TimeoutException;
import java.util.function.Function;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.mockito.ArgumentCaptor;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.mock.env.MockEnvironment;
import org.springframework.web.ErrorResponseException;
import org.springframework.web.reactive.function.client.ClientResponse;
import org.springframework.web.reactive.function.client.WebClient;
import org.springframework.web.reactive.function.client.WebClient.RequestHeadersSpec;
import org.springframework.web.reactive.function.client.WebClient.RequestHeadersUriSpec;
import org.springframework.web.reactive.function.client.WebClient.ResponseSpec;
import org.springframework.web.reactive.function.client.WebClientResponseException;
import org.springframework.web.server.ResponseStatusException;
import org.springframework.web.util.UriComponentsBuilder;
import reactor.core.publisher.Mono;

class GitLabTokenValidationServiceTest extends BaseUnitTest {

    private WebClient mockWebClient;
    private ScmServerEndpointPolicy endpoints;
    private GitLabTokenValidationService tokenValidationService;

    @BeforeEach
    @SuppressWarnings("unchecked")
    void setUp() {
        mockWebClient = mock(WebClient.class);
        endpoints = spy(new ScmServerEndpointPolicy(
                new MockEnvironment(), WebClient.builder(), new ScmEgressProperties(List.of())));
        lenient().doReturn(mockWebClient).when(endpoints).clientFor(anyString());
        WorkspaceProviderAvailability defaultInstance = new WorkspaceProviderAvailability() {
            @Override
            public IntegrationKind kind() {
                return IntegrationKind.GITLAB;
            }

            @Override
            public Optional<String> hintUrl() {
                return Optional.of("https://gitlab.lrz.de");
            }
        };
        tokenValidationService =
                new GitLabTokenValidationService(endpoints, new ConfiguredGitLabInstance(List.of(defaultInstance)));
    }

    @SuppressWarnings("unchecked")
    private void mockGetRequest(Object response) {
        RequestHeadersUriSpec<?> uriSpec = mock(RequestHeadersUriSpec.class);
        RequestHeadersSpec<?> headersSpec = mock(RequestHeadersSpec.class);
        ResponseSpec responseSpec = mock(ResponseSpec.class);

        when(mockWebClient.get()).thenReturn((RequestHeadersUriSpec) uriSpec);
        lenient().when(uriSpec.uri(anyString())).thenReturn((RequestHeadersSpec) headersSpec);
        lenient().when(uriSpec.uri(anyString(), any(Object.class))).thenReturn((RequestHeadersSpec) headersSpec);
        when(headersSpec.header(anyString(), anyString())).thenReturn((RequestHeadersSpec) headersSpec);
        lenient().doReturn(headersSpec).when(headersSpec).attribute(anyString(), any());
        when(headersSpec.retrieve()).thenReturn(responseSpec);
        when(responseSpec.bodyToMono(any(Class.class))).thenReturn(Mono.justOrEmpty(response));
    }

    @SuppressWarnings("unchecked")
    private void mockGetRequestThrows(Exception exception) {
        RequestHeadersUriSpec<?> uriSpec = mock(RequestHeadersUriSpec.class);
        RequestHeadersSpec<?> headersSpec = mock(RequestHeadersSpec.class);
        ResponseSpec responseSpec = mock(ResponseSpec.class);

        when(mockWebClient.get()).thenReturn((RequestHeadersUriSpec) uriSpec);
        lenient().when(uriSpec.uri(anyString())).thenReturn((RequestHeadersSpec) headersSpec);
        lenient().when(uriSpec.uri(anyString(), any(Object.class))).thenReturn((RequestHeadersSpec) headersSpec);
        when(headersSpec.header(anyString(), anyString())).thenReturn((RequestHeadersSpec) headersSpec);
        lenient().doReturn(headersSpec).when(headersSpec).attribute(anyString(), any());
        when(headersSpec.retrieve()).thenReturn(responseSpec);
        lenient().when(responseSpec.bodyToMono(any(Class.class))).thenReturn(Mono.error(exception));
    }

    private void respondWithLargeGroup() {
        WebClient client = WebClient.builder()
                .exchangeFunction(request -> {
                    boolean omitProjects =
                            "with_projects=false".equals(request.url().getRawQuery());
                    String projects =
                            omitProjects ? "" : ",\"projects\":[{\"description\":\"" + "x".repeat(300_000) + "\"}]";
                    String body = "{\"id\":42,\"name\":\"Test group\",\"full_path\":\"my-group\"" + projects + "}";
                    return Mono.just(ClientResponse.create(HttpStatus.OK)
                            .header(HttpHeaders.CONTENT_TYPE, MediaType.APPLICATION_JSON_VALUE)
                            .body(body)
                            .build());
                })
                .build();
        lenient().doReturn(client).when(endpoints).clientFor(anyString());
    }

    @Test
    void shouldAskForTheExactSubgroupAsOneEncodedGroupPath() {
        var client = WebClient.builder()
                .exchangeFunction(request -> {
                    assertThat(request.url().getRawPath()).isEqualTo("/api/v4/groups/team%2Fsub");
                    return Mono.just(ClientResponse.create(HttpStatus.OK)
                            .header(HttpHeaders.CONTENT_TYPE, MediaType.APPLICATION_JSON_VALUE)
                            .body("""
                            {"id":42,"name":"Subgroup","full_path":"team/sub"}
                            """)
                            .build());
                })
                .build();
        lenient().doReturn(client).when(endpoints).clientFor(anyString());

        assertThat(tokenValidationService.account("token", null, "team/sub")).isEqualTo(new Account(42L, "team/sub"));
    }

    @ParameterizedTest
    @EnumSource(
            value = HttpStatus.class,
            names = {"NOT_FOUND", "UNAUTHORIZED", "FORBIDDEN"})
    void shouldRefuseAPersonalNamespaceOrARefusedTokenWhenGitLabReturnsNoGroup(HttpStatus response) {
        mockGetRequestThrows(refusal(response));

        assertThatThrownBy(() -> tokenValidationService.account("token", null, "alex"))
                .isInstanceOfSatisfying(
                        ResponseStatusException.class,
                        refused -> assertThat(refused.getStatusCode()).isEqualTo(HttpStatus.UNPROCESSABLE_CONTENT));
    }

    @Test
    void shouldRefuseCreationWhenGitLabIsUnreachable() {
        mockGetRequestThrows(new IllegalStateException("Connection refused"));

        assertThatThrownBy(() -> tokenValidationService.account("token", null, "team"))
                .isInstanceOfSatisfying(
                        ResponseStatusException.class,
                        refused -> assertThat(refused.getStatusCode()).isEqualTo(HttpStatus.BAD_GATEWAY));
    }

    @Test
    void shouldResolveTheNativeGroupIdFromGitLabBeforeWorkspaceCreation() {
        mockGetRequest(new GitLabTokenValidationService.GitLabGroupResponse(42L, "Group", "my-group", null, null));
        assertThat(tokenValidationService.account("token", null, "my-group")).isEqualTo(new Account(42L, "my-group"));
    }

    @Test
    void shouldResolveTheGroupWhenItsProjectDetailsExceedTheResponseLimit() {
        respondWithLargeGroup();

        assertThat(tokenValidationService.account("token", null, "my-group")).isEqualTo(new Account(42L, "my-group"));
    }

    @Test
    void shouldRefuseAGroupResponseThatNamesAnotherGroup() {
        mockGetRequest(new GitLabTokenValidationService.GitLabGroupResponse(42L, "Other", "other-group", null, null));
        assertThatThrownBy(() -> tokenValidationService.account("token", null, "my-group"))
                .isInstanceOf(ResponseStatusException.class)
                .hasMessageContaining("Check that it exists and that the token can read it.");
    }

    @Test
    void shouldReadTheGroupByItsIdAndGiveItsPresentPath() {
        respondToGroup42("""
                {"id":42,"name":"Group","full_path":"team/renamed"}
                """);

        assertThat(tokenValidationService.account("token", null, 42L)).isEqualTo(new Account(42L, "team/renamed"));
    }

    @ParameterizedTest
    @ValueSource(strings = {"{\"id\":43,\"full_path\":\"team/other\"}", "{\"id\":42}", "{}"})
    void shouldRefuseAnAnswerThatDoesNotNameTheGroupOfTheId(String answer) {
        respondToGroup42(answer);

        assertThatThrownBy(() -> tokenValidationService.account("token", null, 42L))
                .isInstanceOfSatisfying(ResponseStatusException.class, refused -> {
                    assertThat(refused.getStatusCode()).isEqualTo(HttpStatus.BAD_GATEWAY);
                    assertThat(refused.getReason())
                            .isEqualTo("GitLab did not confirm the group. Try again in a moment.");
                });
    }

    private void respondToGroup42(String body) {
        var client = WebClient.builder()
                .exchangeFunction(request -> {
                    assertThat(request.url().getRawPath()).isEqualTo("/api/v4/groups/42");
                    return Mono.just(ClientResponse.create(HttpStatus.OK)
                            .header(HttpHeaders.CONTENT_TYPE, MediaType.APPLICATION_JSON_VALUE)
                            .body(body)
                            .build());
                })
                .build();
        lenient().doReturn(client).when(endpoints).clientFor(anyString());
    }

    /** GitLab answers every request with {@code answer}. */
    private void answerWith(Mono<ClientResponse> answer) {
        WebClient client =
                WebClient.builder().exchangeFunction(request -> answer).build();
        lenient().doReturn(client).when(endpoints).clientFor(anyString());
    }

    private static Mono<ClientResponse> status(HttpStatus status, String... headers) {
        var answer = ClientResponse.create(status);
        for (int i = 0; i < headers.length; i += 2) answer.header(headers[i], headers[i + 1]);
        return Mono.just(answer.build());
    }

    /** The requests to GitLab before a workspace exists: three of the setup page, two of the creation. */
    enum SetupRequest {
        TOKEN_CHECK,
        GROUPS,
        PROJECTS,
        CHOSEN_GROUP,
        CHOSEN_PROJECTS;

        Object send(GitLabTokenValidationService service) {
            return switch (this) {
                case TOKEN_CHECK -> service.validateToken("glpat-test", null);
                case GROUPS -> service.listAccessibleGroups("glpat-test", null, null, null);
                case PROJECTS -> service.listGroupProjects("glpat-test", null, "my-group", null, null);
                case CHOSEN_GROUP -> service.account("glpat-test", null, 42L);
                case CHOSEN_PROJECTS -> service.verify("glpat-test", null, "my-group", List.of(11L));
            };
        }
    }

    /** Every setup request gives the same answer to the same refusal of GitLab. */
    @Nested
    class AnswerToARefusal {

        private ErrorResponseException refusalOf(SetupRequest request) {
            Throwable thrown = catchThrowable(() -> request.send(tokenValidationService));
            assertThat(thrown).as("the refusal of GitLab").isInstanceOf(ErrorResponseException.class);
            return (ErrorResponseException) thrown;
        }

        private void assertLimit(SetupRequest request, String retryAfter, String reason) {
            ErrorResponseException refused = refusalOf(request);
            assertThat(refused.getStatusCode()).isEqualTo(HttpStatus.SERVICE_UNAVAILABLE);
            assertThat(refused.getHeaders().getFirst(HttpHeaders.RETRY_AFTER)).isEqualTo(retryAfter);
            assertThat(refused.getBody().getDetail()).isEqualTo(reason);
        }

        @ParameterizedTest
        @EnumSource
        void shouldSayThatGitLabDoesNotAcceptTheTokenWhenItAnswers401(SetupRequest request) {
            answerWith(status(HttpStatus.UNAUTHORIZED));

            ErrorResponseException refused = refusalOf(request);

            assertThat(refused.getStatusCode()).isEqualTo(HttpStatus.UNPROCESSABLE_CONTENT);
            assertThat(refused.getBody().getDetail()).startsWith("GitLab does not accept this token.");
        }

        @ParameterizedTest
        @EnumSource
        void shouldAskForTheApiScopeWhenGitLabForbidsTheRequest(SetupRequest request) {
            answerWith(status(HttpStatus.FORBIDDEN));

            ErrorResponseException refused = refusalOf(request);

            assertThat(refused.getStatusCode()).isEqualTo(HttpStatus.UNPROCESSABLE_CONTENT);
            assertThat(refused.getBody().getDetail()).contains("api scope").doesNotContain("does not accept");
        }

        @ParameterizedTest
        @EnumSource
        void shouldPassOnTheWaitThatGitLabNames(SetupRequest request) {
            answerWith(status(HttpStatus.TOO_MANY_REQUESTS, HttpHeaders.RETRY_AFTER, "90"));

            assertLimit(request, "90", "GitLab limits requests at the moment. Try again in 2 minutes.");
        }

        @ParameterizedTest
        @EnumSource
        void shouldNameAMinuteWhenGitLabNamesNoWait(SetupRequest request) {
            answerWith(status(HttpStatus.TOO_MANY_REQUESTS));

            assertLimit(request, "60", "GitLab limits requests at the moment. Try again in 1 minute.");
        }

        @ParameterizedTest
        @EnumSource
        void shouldTellALimitFromMissingRightsWhenGitLabAnswers403WithAWait(SetupRequest request) {
            answerWith(status(HttpStatus.FORBIDDEN, HttpHeaders.RETRY_AFTER, "3601"));

            assertLimit(request, "3601", "GitLab limits requests at the moment. Try again in 2 hours.");
        }

        @ParameterizedTest
        @EnumSource
        void shouldKeepAWaitThatNoClockCanHoldAPositiveNumber(SetupRequest request) {
            answerWith(status(HttpStatus.TOO_MANY_REQUESTS, HttpHeaders.RETRY_AFTER, "9".repeat(40)));

            ErrorResponseException refused = refusalOf(request);

            assertThat(refused.getStatusCode()).isEqualTo(HttpStatus.SERVICE_UNAVAILABLE);
            assertThat(refused.getHeaders().getFirst(HttpHeaders.RETRY_AFTER))
                    .satisfies(wait -> assertThat(Long.parseLong(wait)).isPositive());
            assertThat(refused.getBody().getDetail())
                    .isEqualTo("GitLab limits requests at the moment. Try again later.");
        }

        @Test
        void shouldRoundTheWaitUpWhenGitLabNamesTheEndOfItsLimit() {
            long reset = Instant.now().getEpochSecond() + 125;
            answerWith(status(HttpStatus.TOO_MANY_REQUESTS, "RateLimit-Reset", Long.toString(reset)));

            ErrorResponseException refused = refusalOf(SetupRequest.TOKEN_CHECK);
            long waited =
                    Long.parseLong(Objects.requireNonNull(refused.getHeaders().getFirst(HttpHeaders.RETRY_AFTER)));

            assertThat(Instant.now().plusSeconds(waited)).isAfterOrEqualTo(Instant.ofEpochSecond(reset));
            assertThat(waited).isLessThanOrEqualTo(125);
        }

        @ParameterizedTest
        @EnumSource
        void shouldBlameNeitherTheTokenNorTheReaderWhenGitLabDoesNotAnswer(SetupRequest request) {
            List<Mono<ClientResponse>> outages = List.of(
                    status(HttpStatus.SERVICE_UNAVAILABLE),
                    status(HttpStatus.OK),
                    Mono.error(new TimeoutException("no answer in time")),
                    Mono.error(new IllegalStateException("connection reset")));
            for (Mono<ClientResponse> outage : outages) {
                answerWith(outage);

                ErrorResponseException refused = refusalOf(request);

                assertThat(refused.getStatusCode()).isEqualTo(HttpStatus.BAD_GATEWAY);
                assertThat(refused.getHeaders().containsHeader(HttpHeaders.RETRY_AFTER))
                        .isFalse();
                assertThat(refused.getBody().getDetail())
                        .startsWith("GitLab did not")
                        .endsWith("Try again in a moment.")
                        .doesNotContain("accept");
            }
        }

        @Test
        void shouldNameTheGroupWhenGitLabDoesNotFindIt() {
            answerWith(status(HttpStatus.NOT_FOUND));

            ErrorResponseException refused = refusalOf(SetupRequest.PROJECTS);

            assertThat(refused.getStatusCode()).isEqualTo(HttpStatus.UNPROCESSABLE_CONTENT);
            assertThat(refused.getBody().getDetail())
                    .isEqualTo("Group my-group was not found, or this token cannot read it.");
        }
    }

    @Nested
    class ValidateToken {

        @Test
        void shouldNameTheUserOfAnAcceptedToken() {
            mockGetRequest(
                    new GitLabTokenValidationService.GitLabUserResponse(42L, "testuser", "Test User", null, null));

            GitLabTokenValidationResponseDTO result = tokenValidationService.validateToken("glpat-test", null);

            assertThat(result).isEqualTo(new GitLabTokenValidationResponseDTO("testuser", 42L));
        }

        @Test
        void shouldAcceptNoTokenWhenGitLabNamesNoUser() {
            answerWith(status(HttpStatus.OK));

            assertStatus(
                    catchThrowable(() -> tokenValidationService.validateToken("glpat-test", null)),
                    HttpStatus.BAD_GATEWAY);
        }

        @Test
        void shouldValidateAgainstTheDefaultInstanceWhenItIsSpelledDifferently() {
            mockGetRequest(new GitLabTokenValidationService.GitLabUserResponse(99L, "lrz-user", "LRZ", null, null));

            GitLabTokenValidationResponseDTO result =
                    tokenValidationService.validateToken("glpat-test", "HTTPS://GitLab.LRZ.de:443");

            assertThat(result.username()).isEqualTo("lrz-user");
            verify(endpoints).clientFor("https://gitlab.lrz.de");
        }

        @Test
        void shouldRefuseBeforeAnyRequestWhenInstanceIsNotTheDefault() {
            for (String serverUrl : List.of("https://gitlab.example.com", "https://gitlab.lrz.de:8443")) {
                assertThatThrownBy(() -> tokenValidationService.validateToken("glpat-test", serverUrl))
                        .isInstanceOfSatisfying(
                                ResponseStatusException.class,
                                e -> assertThat(e.getStatusCode()).isEqualTo(HttpStatus.UNPROCESSABLE_CONTENT));
            }
            verify(endpoints, never()).clientFor(anyString());
        }
    }

    @Nested
    class ListAccessibleGroups {

        private static final String PAGE_ONE = """
                [{"id":1,"name":"My Group","full_path":"my-org/my-group","visibility":"private"},
                 {"id":2,"name":" ","full_path":"public-group","visibility":"public"}]
                """;
        private static final String PAGE_TWO = """
                [{"id":101,"name":"Group 101","full_path":"my-org/group-101"}]
                """;

        private final List<URI> requests = new ArrayList<>();

        private void answerWithGroups(Function<URI, String> body, Function<URI, @Nullable String> nextPage) {
            WebClient client = WebClient.builder()
                    .exchangeFunction(request -> {
                        requests.add(request.url());
                        assertThat(request.headers().getFirst(HttpHeaders.AUTHORIZATION))
                                .isEqualTo("Bearer glpat-test");
                        var answer = ClientResponse.create(HttpStatus.OK)
                                .header(HttpHeaders.CONTENT_TYPE, MediaType.APPLICATION_JSON_VALUE)
                                .body(body.apply(request.url()));
                        String next = nextPage.apply(request.url());
                        if (next != null) answer.header("X-Next-Page", next);
                        return Mono.just(answer.build());
                    })
                    .build();
            lenient().doReturn(client).when(endpoints).clientFor(anyString());
        }

        private static String page(URI request) {
            return Objects.requireNonNull(UriComponentsBuilder.fromUri(request)
                    .build()
                    .getQueryParams()
                    .getFirst("page"));
        }

        @Test
        void shouldReachAGroupOnTheSecondPage() {
            answerWithGroups(
                    request -> page(request).equals("1") ? PAGE_ONE : PAGE_TWO,
                    request -> page(request).equals("1") ? "2" : "");

            CursorPageDTO<GitLabGroupDTO> first =
                    tokenValidationService.listAccessibleGroups("glpat-test", null, null, null);
            CursorPageDTO<GitLabGroupDTO> second =
                    tokenValidationService.listAccessibleGroups("glpat-test", null, first.nextCursor(), null);

            assertThat(first.content())
                    .extracting(GitLabGroupDTO::id, GitLabGroupDTO::name, GitLabGroupDTO::fullPath)
                    .containsExactly(
                            tuple(1L, "My Group", "my-org/my-group"), tuple(2L, "public-group", "public-group"));
            assertThat(second.content())
                    .extracting(GitLabGroupDTO::id, GitLabGroupDTO::fullPath)
                    .containsExactly(tuple(101L, "my-org/group-101"));
            assertThat(second.nextCursor()).isNull();
            assertThat(requests)
                    .allSatisfy(request -> assertThat(request.getQuery())
                            .contains("min_access_level=10", "per_page=100")
                            .doesNotContain("search"));
        }

        @Test
        void shouldSendTheSearchToGitLabAsOneEncodedParameter() {
            answerWithGroups(_ -> PAGE_TWO, _ -> "");

            tokenValidationService.listAccessibleGroups("glpat-test", null, null, " R&D/ä b+c?page=9 ");

            assertThat(requests)
                    .singleElement()
                    .satisfies(request -> assertThat(request.getRawQuery())
                            .endsWith("&page=1&search=R%26D%2F%C3%A4%20b%2Bc%3Fpage%3D9"));
        }

        @Test
        void shouldReturnNoGroupsWhenGitLabHasNone() {
            answerWithGroups(_ -> "[]", _ -> "");

            CursorPageDTO<GitLabGroupDTO> groups =
                    tokenValidationService.listAccessibleGroups("glpat-test", null, null, null);

            assertThat(groups).isEqualTo(CursorPageDTO.empty());
        }

        @Test
        void shouldFailInsteadOfCallingAPageTheLastWhenGitLabDoesNotSayWhatFollows() {
            // A missing header, a page that is no number, and a page that does not come after this one.
            for (String next : Arrays.asList(null, "not-a-page", "1")) {
                answerWithGroups(_ -> PAGE_ONE, _ -> next);

                assertStatus(
                        catchThrowable(
                                () -> tokenValidationService.listAccessibleGroups("glpat-test", null, null, null)),
                        HttpStatus.BAD_GATEWAY);
            }
        }

        @Test
        void shouldFailWhenAGroupHasNoIdentity() {
            for (String group : List.of("{\"id\":0,\"full_path\":\"zero\"}", "{\"id\":3,\"name\":\"No path\"}")) {
                answerWithGroups(_ -> "[" + group + "]", _ -> "");

                assertStatus(
                        catchThrowable(
                                () -> tokenValidationService.listAccessibleGroups("glpat-test", null, null, null)),
                        HttpStatus.BAD_GATEWAY);
            }
        }

        @Test
        void shouldRefuseACursorThatNamesNoPageBeforeAnyRequest() {
            for (String cursor : List.of("soon", "0", "-1", "99999999999")) {
                assertStatus(
                        catchThrowable(
                                () -> tokenValidationService.listAccessibleGroups("glpat-test", null, cursor, null)),
                        HttpStatus.BAD_REQUEST);
            }
            verify(endpoints, never()).clientFor(anyString());
        }

        @Test
        void shouldRefuseBeforeAnyRequestWhenInstanceIsNotTheDefault() {
            assertThatThrownBy(() -> tokenValidationService.listAccessibleGroups(
                            "glpat-test", "https://gitlab.example.com", null, null))
                    .isInstanceOfSatisfying(
                            ResponseStatusException.class,
                            e -> assertThat(e.getStatusCode()).isEqualTo(HttpStatus.UNPROCESSABLE_CONTENT));
            verify(endpoints, never()).clientFor(anyString());
        }
    }

    private static GitLabTokenValidationService.GitLabProjectItem project(long id, String fullPath) {
        return new GitLabTokenValidationService.GitLabProjectItem(
                id, fullPath.substring(fullPath.lastIndexOf('/') + 1), fullPath, "https://gitlab.lrz.de/" + fullPath);
    }

    private static WebClientResponseException refusal(HttpStatus status) {
        return WebClientResponseException.create(
                status.value(), status.getReasonPhrase(), HttpHeaders.EMPTY, new byte[0], StandardCharsets.UTF_8);
    }

    private static void assertStatus(Throwable thrown, HttpStatus expected) {
        assertThat(thrown)
                .isInstanceOfSatisfying(
                        ResponseStatusException.class,
                        e -> assertThat(e.getStatusCode()).isEqualTo(expected));
    }

    @Nested
    class VerifySelectedProjects {

        /** Answers each project read by the id in its path variables; also records the token each read carried. */
        @SuppressWarnings("unchecked")
        private void mockProjects(Map<Long, Mono<GitLabTokenValidationService.GitLabProjectItem>> byId) {
            RequestHeadersUriSpec<?> uriSpec = mock(RequestHeadersUriSpec.class);
            when(mockWebClient.get()).thenReturn((RequestHeadersUriSpec) uriSpec);
            when(uriSpec.uri(anyString(), anyMap())).thenAnswer(invocation -> {
                Map<String, ?> variables = invocation.getArgument(1);
                long id = ((Number) Objects.requireNonNull(variables.get("id"))).longValue();
                RequestHeadersSpec<?> headersSpec = mock(RequestHeadersSpec.class);
                ResponseSpec responseSpec = mock(ResponseSpec.class);
                when(headersSpec.header(HttpHeaders.AUTHORIZATION, "Bearer glpat-test"))
                        .thenReturn((RequestHeadersSpec) headersSpec);
                when(headersSpec.retrieve()).thenReturn(responseSpec);
                when(responseSpec.bodyToMono(eq(GitLabTokenValidationService.GitLabProjectItem.class)))
                        .thenReturn(byId.getOrDefault(id, Mono.empty()));
                return headersSpec;
            });
        }

        @Test
        void shouldKeepGitLabsIdentityForEachProjectInsideTheGroupAndItsSubgroups() {
            mockProjects(Map.of(
                    11L, Mono.just(project(11L, "My-Group/direct")),
                    12L, Mono.just(project(12L, "my-group/sub/nested"))));

            List<SelectedRepository> verified =
                    tokenValidationService.verify("glpat-test", null, "my-group", List.of(12L, 11L));

            assertThat(verified)
                    .containsExactly(
                            new SelectedRepository(12L, "my-group/sub/nested"),
                            new SelectedRepository(11L, "My-Group/direct"));
            verify(endpoints).clientFor("https://gitlab.lrz.de");
        }

        @Test
        void shouldRefuseAProjectWhoseNamespaceIsOutsideTheGroup() {
            // A project shared into the group keeps its own namespace; a sibling group may share the prefix.
            for (String foreign : List.of("other-group/shared", "my-group-two/lookalike", "my-group")) {
                mockProjects(Map.of(21L, Mono.just(project(21L, foreign))));

                assertStatus(
                        catchThrowable(
                                () -> tokenValidationService.verify("glpat-test", null, "my-group", List.of(21L))),
                        HttpStatus.UNPROCESSABLE_CONTENT);
            }
        }

        @Test
        void shouldRefuseTheWholeSelectionWhenOneProjectCannotBeRead() {
            for (HttpStatus refused : List.of(HttpStatus.UNAUTHORIZED, HttpStatus.FORBIDDEN, HttpStatus.NOT_FOUND)) {
                mockProjects(
                        Map.of(31L, Mono.just(project(31L, "my-group/readable")), 32L, Mono.error(refusal(refused))));

                assertStatus(
                        catchThrowable(
                                () -> tokenValidationService.verify("glpat-test", null, "my-group", List.of(31L, 32L))),
                        HttpStatus.UNPROCESSABLE_CONTENT);
            }
        }

        @Test
        void shouldFailWithoutChoosingWhenGitLabMisreportsOrCannotAnswer() {
            List<Mono<GitLabTokenValidationService.GitLabProjectItem>> answers = List.of(
                    Mono.just(project(99L, "my-group/another-id")),
                    Mono.just(new GitLabTokenValidationService.GitLabProjectItem(41L, "no-path", null, null)),
                    Mono.empty(),
                    Mono.error(refusal(HttpStatus.SERVICE_UNAVAILABLE)),
                    Mono.error(new IllegalStateException("connection reset")));
            for (Mono<GitLabTokenValidationService.GitLabProjectItem> answer : answers) {
                mockProjects(Map.of(41L, answer));

                assertStatus(
                        catchThrowable(
                                () -> tokenValidationService.verify("glpat-test", null, "my-group", List.of(41L))),
                        HttpStatus.BAD_GATEWAY);
            }
        }

        @Test
        void shouldRefuseBeforeAnyRequestWhenInstanceIsNotTheDefault() {
            assertStatus(
                    catchThrowable(() -> tokenValidationService.verify(
                            "glpat-test", "https://gitlab.example.com", "my-group", List.of(1L))),
                    HttpStatus.UNPROCESSABLE_CONTENT);
            verify(endpoints, never()).clientFor(anyString());
        }
    }

    @Nested
    class ListGroupProjects {

        @SuppressWarnings("unchecked")
        private RequestHeadersUriSpec<?> mockPage(
                Mono<ResponseEntity<List<GitLabTokenValidationService.GitLabProjectItem>>> page) {
            RequestHeadersUriSpec<?> uriSpec = mock(RequestHeadersUriSpec.class);
            RequestHeadersSpec<?> headersSpec = mock(RequestHeadersSpec.class);
            ResponseSpec responseSpec = mock(ResponseSpec.class);
            when(mockWebClient.get()).thenReturn((RequestHeadersUriSpec) uriSpec);
            when(uriSpec.uri(anyString(), anyMap())).thenReturn((RequestHeadersSpec) headersSpec);
            when(headersSpec.header(HttpHeaders.AUTHORIZATION, "Bearer glpat-test"))
                    .thenReturn((RequestHeadersSpec) headersSpec);
            when(headersSpec.retrieve()).thenReturn(responseSpec);
            when(responseSpec.toEntityList(eq(GitLabTokenValidationService.GitLabProjectItem.class)))
                    .thenReturn(page);
            return uriSpec;
        }

        private static Mono<ResponseEntity<List<GitLabTokenValidationService.GitLabProjectItem>>> page(
                String nextPage, GitLabTokenValidationService.GitLabProjectItem... projects) {
            return Mono.just(ResponseEntity.ok().header("X-Next-Page", nextPage).body(List.of(projects)));
        }

        @Test
        void shouldListSubgroupProjectsWithoutSharedOnesAndSayWhichPageFollows() {
            RequestHeadersUriSpec<?> uriSpec = mockPage(page(
                    "3",
                    project(1L, "my-group/direct"),
                    project(2L, "my-group/sub/nested"),
                    project(3L, "other-group/shared-in")));

            CursorPageDTO<GitLabProjectDTO> result =
                    tokenValidationService.listGroupProjects("glpat-test", null, " my-group ", "2", "nest");

            assertThat(result.content())
                    .extracting(GitLabProjectDTO::id, GitLabProjectDTO::fullPath)
                    .containsExactly(tuple(1L, "my-group/direct"), tuple(2L, "my-group/sub/nested"));
            assertThat(result.nextCursor()).isEqualTo("3");
            ArgumentCaptor<String> template = ArgumentCaptor.captor();
            ArgumentCaptor<Map<String, Object>> variables = ArgumentCaptor.captor();
            verify(uriSpec).uri(template.capture(), variables.capture());
            assertThat(template.getValue())
                    .startsWith("https://gitlab.lrz.de/api/v4/groups/{group}/projects?")
                    .contains("include_subgroups=true", "with_shared=false", "search={search}")
                    .doesNotContain("glpat-test");
            assertThat(variables.getValue())
                    .containsEntry("group", "my-group")
                    .containsEntry("page", 2)
                    .containsEntry("perPage", 100)
                    .containsEntry("search", "nest")
                    .doesNotContainValue("glpat-test");
        }

        @Test
        void shouldReportTheLastPageWhenGitLabNamesNoNextPage() {
            mockPage(page("", project(1L, "my-group/last")));

            CursorPageDTO<GitLabProjectDTO> result =
                    tokenValidationService.listGroupProjects("glpat-test", null, "my-group", "4", null);

            assertThat(result.nextCursor()).isNull();
            assertThat(result.content()).extracting(GitLabProjectDTO::fullPath).containsExactly("my-group/last");
        }

        @Test
        void shouldFailInsteadOfCallingAPageCompleteWhenGitLabDoesNotSayWhatFollows() {
            List<Mono<ResponseEntity<List<GitLabTokenValidationService.GitLabProjectItem>>>> answers = List.of(
                    Mono.just(ResponseEntity.ok().body(List.of(project(1L, "my-group/a")))),
                    page("not-a-page", project(1L, "my-group/a")),
                    page("1", project(1L, "my-group/a")),
                    page("", new GitLabTokenValidationService.GitLabProjectItem(null, "nameless", null, null)),
                    page("", new GitLabTokenValidationService.GitLabProjectItem(0L, "zero", "my-group/zero", null)),
                    Mono.error(refusal(HttpStatus.SERVICE_UNAVAILABLE)),
                    Mono.error(new IllegalStateException("connection reset")));
            for (Mono<ResponseEntity<List<GitLabTokenValidationService.GitLabProjectItem>>> answer : answers) {
                mockPage(answer);

                assertStatus(
                        catchThrowable(() ->
                                tokenValidationService.listGroupProjects("glpat-test", null, "my-group", null, null)),
                        HttpStatus.BAD_GATEWAY);
            }
        }

        @Test
        void shouldRefuseWithoutAGroupOrOnAnotherInstanceBeforeAnyRequest() {
            assertStatus(
                    catchThrowable(() -> tokenValidationService.listGroupProjects("glpat-test", null, " ", null, null)),
                    HttpStatus.BAD_REQUEST);
            assertStatus(
                    catchThrowable(() ->
                            tokenValidationService.listGroupProjects("glpat-test", null, "my-group", "soon", null)),
                    HttpStatus.BAD_REQUEST);
            assertStatus(
                    catchThrowable(
                            () -> tokenValidationService.listGroupProjects("glpat-test", null, "my-group", "0", null)),
                    HttpStatus.BAD_REQUEST);
            assertStatus(
                    catchThrowable(() -> tokenValidationService.listGroupProjects(
                            "glpat-test", "https://gitlab.example.com", "my-group", null, null)),
                    HttpStatus.UNPROCESSABLE_CONTENT);
            verify(endpoints, never()).clientFor(anyString());
        }
    }
}

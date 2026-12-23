package de.tum.cit.aet.hephaestus.connections.provider.gitlab.connection;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.assertj.core.api.Assertions.catchThrowable;
import static org.assertj.core.api.Assertions.tuple;
import static org.mockito.Mockito.mock;

import de.tum.cit.aet.hephaestus.accounts.identity.spi.IntegrationKind;
import de.tum.cit.aet.hephaestus.connections.connection.SourceCredentials;
import de.tum.cit.aet.hephaestus.connections.provider.gitlab.client.GitLabCallsFixture;
import de.tum.cit.aet.hephaestus.connections.provider.gitlab.client.GitLabClient;
import de.tum.cit.aet.hephaestus.platform.web.CursorPageDTO;
import de.tum.cit.aet.hephaestus.testconfig.BaseUnitTest;
import de.tum.cit.aet.hephaestus.workspaces.dto.GitLabGroupDTO;
import de.tum.cit.aet.hephaestus.workspaces.dto.GitLabProjectDTO;
import de.tum.cit.aet.hephaestus.workspaces.dto.GitLabTokenValidationResponseDTO;
import de.tum.cit.aet.hephaestus.workspaces.spi.WorkspaceProviderAvailability;
import java.net.URI;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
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
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.web.ErrorResponseException;
import org.springframework.web.reactive.function.client.ClientRequest;
import org.springframework.web.reactive.function.client.ClientResponse;
import org.springframework.web.reactive.function.client.ExchangeFunction;
import org.springframework.web.server.ResponseStatusException;
import org.springframework.web.util.UriComponentsBuilder;
import reactor.core.publisher.Mono;

class GitLabTokenValidationServiceTest extends BaseUnitTest {

    private final List<ClientRequest> asked = new ArrayList<>();
    private ExchangeFunction gitlab = _ -> Mono.error(new AssertionError("The test answers nothing"));
    private GitLabTokenValidationService tokenValidationService;

    @BeforeEach
    void setUp() {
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
        GitLabClient calls = GitLabCallsFixture.answeredBy(mock(SourceCredentials.class), request -> {
            asked.add(request);
            return gitlab.exchange(request);
        });
        tokenValidationService =
                new GitLabTokenValidationService(calls, new ConfiguredGitLabInstance(List.of(defaultInstance)));
    }

    /** GitLab answers every request with {@code answer}. */
    private void answerWith(Mono<ClientResponse> answer) {
        gitlab = _ -> answer;
    }

    private static Mono<ClientResponse> json(String body, String... headers) {
        return Mono.fromSupplier(() -> {
            var answer = ClientResponse.create(HttpStatus.OK)
                    .header(HttpHeaders.CONTENT_TYPE, MediaType.APPLICATION_JSON_VALUE)
                    .body(body);
            for (int i = 0; i < headers.length; i += 2) answer.header(headers[i], headers[i + 1]);
            return answer.build();
        });
    }

    private static Mono<ClientResponse> status(HttpStatus status, String... headers) {
        return Mono.fromSupplier(() -> {
            var answer = ClientResponse.create(status);
            for (int i = 0; i < headers.length; i += 2) answer.header(headers[i], headers[i + 1]);
            return answer.build();
        });
    }

    /** The three requests that the setup page sends before a workspace exists. */
    enum SetupRequest {
        TOKEN_CHECK,
        GROUPS,
        PROJECTS;

        Object send(GitLabTokenValidationService service) {
            return switch (this) {
                case TOKEN_CHECK -> service.validateToken("glpat-test", null);
                case GROUPS -> service.listAccessibleGroups("glpat-test", null, null, null);
                case PROJECTS -> service.listGroupProjects("glpat-test", null, "my-group", null, null);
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

        /** The setup page asks for the groups right after the token, and GitLab counts each request during a limit. */
        @Test
        void shouldAskNothingMoreWhileGitLabLimitsTheToken() {
            answerWith(status(HttpStatus.TOO_MANY_REQUESTS, HttpHeaders.RETRY_AFTER, "90", "RateLimit-Limit", "2000"));

            for (SetupRequest request : SetupRequest.values()) {
                assertThat(refusalOf(request).getStatusCode()).isEqualTo(HttpStatus.SERVICE_UNAVAILABLE);
            }

            assertThat(asked).hasSize(1);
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
            answerWith(json("{\"id\":42,\"username\":\"testuser\",\"name\":\"Test User\"}"));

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
            answerWith(json("{\"id\":99,\"username\":\"lrz-user\"}"));

            GitLabTokenValidationResponseDTO result =
                    tokenValidationService.validateToken("glpat-test", "HTTPS://GitLab.LRZ.de:443");

            assertThat(result.username()).isEqualTo("lrz-user");
            assertThat(asked)
                    .extracting(ClientRequest::url)
                    .containsExactly(
                            URI.create("https://gitlab.lrz.de/api/v4/user"),
                            URI.create("https://gitlab.lrz.de/api/v4/personal_access_tokens/self"));
        }

        /** The setup page stops here, before the person chooses a group for a token that cannot write. */
        @Test
        void shouldAskForTheApiScopeWhenTheTokenOnlyReads() {
            gitlab = request -> request.url().getPath().endsWith("/user")
                    ? json("{\"id\":42,\"username\":\"testuser\"}")
                    : json("{\"scopes\":[\"read_api\"]}");

            assertThatThrownBy(() -> tokenValidationService.validateToken("glpat-test", null))
                    .isInstanceOfSatisfying(ResponseStatusException.class, refused -> {
                        assertThat(refused.getStatusCode()).isEqualTo(HttpStatus.UNPROCESSABLE_CONTENT);
                        assertThat(refused.getReason()).contains("Create a token with the api scope");
                    });
        }

        @Test
        void shouldRefuseBeforeAnyRequestWhenInstanceIsNotTheDefault() {
            for (String serverUrl : List.of("https://gitlab.example.com", "https://gitlab.lrz.de:8443")) {
                assertThatThrownBy(() -> tokenValidationService.validateToken("glpat-test", serverUrl))
                        .isInstanceOfSatisfying(
                                ResponseStatusException.class,
                                e -> assertThat(e.getStatusCode()).isEqualTo(HttpStatus.UNPROCESSABLE_CONTENT));
            }
            assertThat(asked).isEmpty();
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

        private void answerWithGroups(Function<URI, String> body, Function<URI, @Nullable String> nextPage) {
            gitlab = request -> {
                assertThat(request.headers().getFirst(HttpHeaders.AUTHORIZATION))
                        .isEqualTo("Bearer glpat-test");
                String next = nextPage.apply(request.url());
                return next == null
                        ? json(body.apply(request.url()))
                        : json(body.apply(request.url()), "X-Next-Page", next);
            };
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
            assertThat(asked)
                    .allSatisfy(request -> assertThat(request.url().getQuery())
                            .contains("min_access_level=10", "per_page=100")
                            .doesNotContain("search"));
        }

        @Test
        void shouldSendTheSearchToGitLabAsOneEncodedParameter() {
            answerWithGroups(_ -> PAGE_TWO, _ -> "");

            tokenValidationService.listAccessibleGroups("glpat-test", null, null, " R&D/ä b+c?page=9 ");

            assertThat(asked)
                    .singleElement()
                    .satisfies(request -> assertThat(request.url().getRawQuery())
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
            assertThat(asked).isEmpty();
        }

        @Test
        void shouldRefuseBeforeAnyRequestWhenInstanceIsNotTheDefault() {
            assertThatThrownBy(() -> tokenValidationService.listAccessibleGroups(
                            "glpat-test", "https://gitlab.example.com", null, null))
                    .isInstanceOfSatisfying(
                            ResponseStatusException.class,
                            e -> assertThat(e.getStatusCode()).isEqualTo(HttpStatus.UNPROCESSABLE_CONTENT));
            assertThat(asked).isEmpty();
        }
    }

    private static String project(long id, String fullPath) {
        return "{\"id\":" + id + ",\"path_with_namespace\":\"" + fullPath + "\"}";
    }

    private static void assertStatus(Throwable thrown, HttpStatus expected) {
        assertThat(thrown)
                .isInstanceOfSatisfying(
                        ResponseStatusException.class,
                        e -> assertThat(e.getStatusCode()).isEqualTo(expected));
    }

    @Nested
    class ListGroupProjects {

        private static Mono<ClientResponse> page(String nextPage, String... projects) {
            return json("[" + String.join(",", projects) + "]", "X-Next-Page", nextPage);
        }

        @Test
        void shouldListSubgroupProjectsWithoutSharedOnesAndSayWhichPageFollows() {
            answerWith(page(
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
            assertThat(asked)
                    .extracting(ClientRequest::url)
                    .containsExactly(URI.create("https://gitlab.lrz.de/api/v4/groups/my-group/projects"
                            + "?include_subgroups=true&with_shared=false&simple=true&order_by=path&sort=asc"
                            + "&per_page=100&page=2&search=nest"));
        }

        @Test
        void shouldReportTheLastPageWhenGitLabNamesNoNextPage() {
            answerWith(page("", project(1L, "my-group/last")));

            CursorPageDTO<GitLabProjectDTO> result =
                    tokenValidationService.listGroupProjects("glpat-test", null, "my-group", "4", null);

            assertThat(result.nextCursor()).isNull();
            assertThat(result.content()).extracting(GitLabProjectDTO::fullPath).containsExactly("my-group/last");
        }

        @Test
        void shouldFailInsteadOfCallingAPageCompleteWhenGitLabDoesNotSayWhatFollows() {
            List<Mono<ClientResponse>> answers = List.of(
                    json("[" + project(1L, "my-group/a") + "]"),
                    page("not-a-page", project(1L, "my-group/a")),
                    page("1", project(1L, "my-group/a")),
                    page("", "{\"name\":\"nameless\"}"),
                    page("", project(0L, "my-group/zero")),
                    status(HttpStatus.SERVICE_UNAVAILABLE),
                    Mono.error(new IllegalStateException("connection reset")));
            for (Mono<ClientResponse> answer : answers) {
                answerWith(answer);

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
            assertThat(asked).isEmpty();
        }
    }
}

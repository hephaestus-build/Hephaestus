package de.tum.cit.aet.hephaestus.connections.provider.gitlab.connection;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import de.tum.cit.aet.hephaestus.accounts.identity.spi.IntegrationKind;
import de.tum.cit.aet.hephaestus.connections.provider.ReplacementCredentialCheck;
import de.tum.cit.aet.hephaestus.connections.provider.WorkspaceConnectionRef;
import de.tum.cit.aet.hephaestus.platform.security.ScmServerEndpointPolicy;
import de.tum.cit.aet.hephaestus.testconfig.BaseUnitTest;
import de.tum.cit.aet.hephaestus.workspaces.spi.RepositoryMonitorQuery;
import de.tum.cit.aet.hephaestus.workspaces.spi.RepositoryMonitorQuery.MonitoredRepository;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.stream.Collectors;
import java.util.stream.LongStream;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.web.reactive.function.client.ClientResponse;
import org.springframework.web.reactive.function.client.WebClient;
import org.springframework.web.server.ResponseStatusException;
import org.springframework.web.util.UriComponentsBuilder;
import reactor.core.publisher.Mono;

class GitLabReplacementTokenCheckTest extends BaseUnitTest {
    private static final String OWN_SERVER = "https://gitlab.own.example.com";

    private final List<String> asked = new ArrayList<>();
    private final ScmServerEndpointPolicy endpoints = mock(ScmServerEndpointPolicy.class);
    private final RepositoryMonitorQuery monitors = mock(RepositoryMonitorQuery.class);
    private final GitLabReplacementTokenCheck check = new GitLabReplacementTokenCheck(endpoints, monitors);

    private void answer(HttpStatus status, String body) {
        WebClient client = WebClient.builder()
                .exchangeFunction(request -> {
                    asked.add(request.url() + " " + request.headers().getFirst(HttpHeaders.AUTHORIZATION));
                    return Mono.just(ClientResponse.create(status)
                            .header(HttpHeaders.CONTENT_TYPE, MediaType.APPLICATION_JSON_VALUE)
                            .body(body)
                            .build());
                })
                .build();
        when(endpoints.clientFor(OWN_SERVER)).thenReturn(client);
    }

    /** Answers the group, and each page of its projects by {@code visibility} and page number. */
    private void answerProjects(Map<String, ClientResponse> pages) {
        WebClient client = WebClient.builder()
                .exchangeFunction(request -> {
                    var query = UriComponentsBuilder.fromUri(request.url()).build();
                    if (request.url().getPath().endsWith("/groups/42")) {
                        return Mono.just(json(HttpStatus.OK, "{\"id\":42,\"name\":\"Group\",\"full_path\":\"group\"}")
                                .build());
                    }
                    var parameters = query.getQueryParams();
                    String visibility = parameters.getFirst("visibility");
                    String page = (visibility == null ? "all" : visibility) + " " + parameters.getFirst("page");
                    asked.add(page);
                    return Mono.just(Objects.requireNonNull(pages.get(page), page));
                })
                .build();
        when(endpoints.clientFor(OWN_SERVER)).thenReturn(client);
    }

    private static ClientResponse.Builder json(HttpStatus status, String body) {
        return ClientResponse.create(status)
                .header(HttpHeaders.CONTENT_TYPE, MediaType.APPLICATION_JSON_VALUE)
                .body(body);
    }

    private static ClientResponse projects(String nextPage, long... ids) {
        return json(
                        HttpStatus.OK,
                        LongStream.of(ids)
                                .mapToObj(id -> "{\"id\":" + id + "}")
                                .collect(Collectors.joining(",", "[", "]")))
                .header("X-Next-Page", nextPage)
                .build();
    }

    private void monitored(long... ids) {
        when(monitors.available(7L))
                .thenReturn(LongStream.of(ids)
                        .mapToObj(id -> new MonitoredRepository("group/" + id, id))
                        .toList());
    }

    private void requireAccess() {
        check.requireAccess(
                new WorkspaceConnectionRef(IntegrationKind.GITLAB, 7L, OWN_SERVER, 11L),
                OWN_SERVER + "/",
                42L,
                "fresh");
    }

    /** The group's path is not compared: a group renamed on GitLab keeps its ID. */
    @Test
    void shouldAcceptATokenThatReadsTheGroupOnTheServerOfTheConnection() {
        answer(HttpStatus.OK, "{\"id\":42,\"name\":\"Group\",\"full_path\":\"renamed-group\"}");

        requireAccess();

        assertThat(asked).containsExactly(OWN_SERVER + "/api/v4/groups/42?with_projects=false Bearer fresh");
    }

    @ParameterizedTest
    @CsvSource({
        "401, 422, does not accept this token",
        "403, 422, cannot read the GitLab group",
        "404, 422, cannot read the GitLab group",
        "500, 502, did not confirm this token"
    })
    void shouldSayWhyATokenIsRefused(int answered, int expected, String reason) {
        answer(HttpStatus.valueOf(answered), "{}");

        assertThatThrownBy(this::requireAccess).isInstanceOfSatisfying(ResponseStatusException.class, refused -> {
            assertThat(refused.getStatusCode().value()).isEqualTo(expected);
            assertThat(refused.getReason()).contains(reason);
        });
    }

    @Test
    void shouldNotTakeAnAnswerAboutAnotherGroupAsConfirmation() {
        answer(HttpStatus.OK, "{\"id\":43,\"name\":\"Other\",\"full_path\":\"other\"}");

        assertThatThrownBy(this::requireAccess)
                .isInstanceOfSatisfying(
                        ResponseStatusException.class,
                        refused -> assertThat(refused.getStatusCode()).isEqualTo(HttpStatus.BAD_GATEWAY));
    }

    @Test
    void shouldRefuseATokenThatReadsTheGroupButNoneOfItsMonitoredProjects() {
        monitored(1L, 2L);
        answerProjects(Map.of("private 1", projects(""), "all 1", projects("")));

        assertRefused(HttpStatus.UNPROCESSABLE_CONTENT, "cannot read the projects that this workspace monitors");
    }

    /** Everyone can read a public project, so it does not show that the token has access. */
    @Test
    void shouldRefuseATokenThatReadsOnlyThePublicOnesOfTheMonitoredProjects() {
        monitored(1L, 2L);
        answerProjects(Map.of("private 1", projects("", 9L), "all 1", projects("", 1L, 9L)));

        assertRefused(HttpStatus.UNPROCESSABLE_CONTENT, "cannot read the projects that this workspace monitors");
    }

    /** One is enough: a project that was deleted on GitLab must not block every new token. */
    @Test
    void shouldAcceptATokenThatReadsOnePrivateMonitoredProjectOnALaterPage() {
        monitored(1L, 2L);
        answerProjects(Map.of("private 1", projects("2", 8L, 9L), "private 2", projects("", 2L)));

        assertThatCode(this::requireAccess).doesNotThrowAnyException();

        assertThat(asked).containsExactly("private 1", "private 2");
    }

    @Test
    void shouldAcceptATokenThatReadsEveryMonitoredProjectWhenNoneIsPrivate() {
        monitored(1L, 2L);
        answerProjects(Map.of("private 1", projects(""), "all 1", projects("2", 1L), "all 2", projects("", 2L)));

        assertThatCode(this::requireAccess).doesNotThrowAnyException();
    }

    @Test
    void shouldNotDecideFromAListThatDoesNotSayWhereItEnds() {
        monitored(1L);
        answerProjects(Map.of("private 1", json(HttpStatus.OK, "[]").build()));

        assertRefused(HttpStatus.BAD_GATEWAY, "did not confirm this token");
    }

    @Test
    void shouldNotDecideWhenGitLabDoesNotListTheProjects() {
        monitored(1L);
        answerProjects(
                Map.of("private 1", json(HttpStatus.SERVICE_UNAVAILABLE, "{}").build()));

        assertRefused(HttpStatus.BAD_GATEWAY, "did not confirm this token");
    }

    private void assertRefused(HttpStatus status, String reason) {
        assertThatThrownBy(this::requireAccess).isInstanceOfSatisfying(ResponseStatusException.class, refused -> {
            assertThat(refused.getStatusCode()).isEqualTo(status);
            assertThat(refused.getReason()).contains(reason);
        });
    }

    /** Without a check the replacement answers 409 and stores nothing, as {@code ConnectionTokenReplacementTest} shows. */
    @ParameterizedTest
    @CsvSource({"true, 1", "false, 0"})
    void shouldCheckTokensOnlyWhileGitLabIsOnForTheServer(boolean enabled, int checks) {
        new ApplicationContextRunner()
                .withBean(ScmServerEndpointPolicy.class, () -> endpoints)
                .withBean(RepositoryMonitorQuery.class, () -> monitors)
                .withUserConfiguration(GitLabReplacementTokenCheck.class, GitLabTokenValidationService.class)
                .withBean(ConfiguredGitLabInstance.class, () -> mock(ConfiguredGitLabInstance.class))
                .withPropertyValues("hephaestus.integration.gitlab.enabled=" + enabled)
                .run(context -> assertThat(context.getBeansOfType(ReplacementCredentialCheck.class))
                        .hasSize(checks));
    }
}

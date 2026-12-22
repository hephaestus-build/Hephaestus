package de.tum.cit.aet.hephaestus.connections.provider.gitlab.connection;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import de.tum.cit.aet.hephaestus.accounts.identity.spi.IntegrationKind;
import de.tum.cit.aet.hephaestus.connections.provider.ReplacementCredentialCheck;
import de.tum.cit.aet.hephaestus.connections.provider.WorkspaceConnectionRef;
import de.tum.cit.aet.hephaestus.platform.security.ScmServerEndpointPolicy;
import de.tum.cit.aet.hephaestus.testconfig.BaseUnitTest;
import java.util.ArrayList;
import java.util.List;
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
import reactor.core.publisher.Mono;

class GitLabReplacementTokenCheckTest extends BaseUnitTest {
    private static final String OWN_SERVER = "https://gitlab.own.example.com";

    private final List<String> asked = new ArrayList<>();
    private final ScmServerEndpointPolicy endpoints = mock(ScmServerEndpointPolicy.class);
    private final GitLabReplacementTokenCheck check = new GitLabReplacementTokenCheck(endpoints);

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

    /** Without a check the replacement answers 409 and stores nothing, as {@code ConnectionTokenReplacementTest} shows. */
    @ParameterizedTest
    @CsvSource({"true, 1", "false, 0"})
    void shouldCheckTokensOnlyWhileGitLabIsOnForTheServer(boolean enabled, int checks) {
        new ApplicationContextRunner()
                .withBean(ScmServerEndpointPolicy.class, () -> endpoints)
                .withUserConfiguration(GitLabReplacementTokenCheck.class, GitLabTokenValidationService.class)
                .withBean(ConfiguredGitLabInstance.class, () -> mock(ConfiguredGitLabInstance.class))
                .withPropertyValues("hephaestus.integration.gitlab.enabled=" + enabled)
                .run(context -> assertThat(context.getBeansOfType(ReplacementCredentialCheck.class))
                        .hasSize(checks));
    }
}

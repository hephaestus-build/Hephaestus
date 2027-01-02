package de.tum.cit.aet.hephaestus.context.integrations.gitlab.connections.connection;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import de.tum.cit.aet.hephaestus.context.connections.integrations.ConnectionCheck.Answer;
import de.tum.cit.aet.hephaestus.context.connections.integrations.ConnectionCheckDTO;
import de.tum.cit.aet.hephaestus.context.integrations.gitlab.connections.client.GitLabCallsFixture;
import de.tum.cit.aet.hephaestus.platform.web.errors.EntityNotFoundException;
import de.tum.cit.aet.hephaestus.testconfig.BaseUnitTest;
import java.time.Instant;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.web.reactive.function.client.ClientResponse;
import reactor.core.publisher.Mono;

class GitLabConnectionCheckTest extends BaseUnitTest {
    private static final String SELF = "/api/v4/personal_access_tokens/self";
    private static final String USER = "/api/v4/user";

    private final Map<String, ClientResponse.Builder> answers = new HashMap<>();
    private final List<String> asked = new ArrayList<>();
    private final GitLabConnectionCheck check = new GitLabConnectionCheck(GitLabCallsFixture.answeredBy(
            1, "https://gitlab.example.com", "stored", request -> {
                String path = request.url().getPath();
                asked.add(request.method() + " " + path);
                return Mono.just(Objects.requireNonNull(answers.get(path), path).build());
            }));

    private void answer(String path, HttpStatus status, String body) {
        answers.put(
                path,
                ClientResponse.create(status)
                        .header(HttpHeaders.CONTENT_TYPE, MediaType.APPLICATION_JSON_VALUE)
                        .body(body));
    }

    private Answer check() {
        return check.check(1, 5);
    }

    @Test
    void shouldReportTheDescriptionOfTheToken() {
        answer(SELF, HttpStatus.OK, """
                {"name":"hephaestus","scopes":["api"],"expires_at":"2027-03-01","last_used_at":"2027-01-01T08:00:00Z"}
                """);
        assertThat(check())
                .isEqualTo(new Answer.Known(new ConnectionCheckDTO(
                        true,
                        List.of(),
                        true,
                        "hephaestus",
                        null,
                        Instant.parse("2027-03-01T00:00:00Z"),
                        Instant.parse("2027-01-01T08:00:00Z"))));
        assertThat(asked).containsExactly("GET " + SELF);
    }

    @Test
    void shouldNameTheMissingScopeWhenTheTokenOnlyReads() {
        answer(SELF, HttpStatus.OK, "{\"scopes\":[\"read_api\"]}");
        assertThat(check()).isEqualTo(new Answer.Known(ConnectionCheckDTO.permitted(List.of("api"), false)));
    }

    @Test
    void shouldAskForTheUserWhenTheTokenMayNotReadItself() {
        answer(SELF, HttpStatus.FORBIDDEN, "{}");
        answer(USER, HttpStatus.OK, "{\"id\":5}");
        assertThat(check()).isEqualTo(new Answer.Known(ConnectionCheckDTO.undescribed()));
        answer(USER, HttpStatus.UNAUTHORIZED, "{}");
        assertThat(check()).isEqualTo(new Answer.Known(ConnectionCheckDTO.refused()));
    }

    @Test
    void shouldSeparateARefusedTokenFromAFailure() {
        answer(SELF, HttpStatus.UNAUTHORIZED, "{}");
        assertThat(check()).isEqualTo(new Answer.Known(ConnectionCheckDTO.refused()));
        answer(SELF, HttpStatus.BAD_GATEWAY, "{}");
        assertThat(check()).isInstanceOf(Answer.Unknown.class);
    }

    @Test
    void shouldFindNothingWhenTheWorkspaceHasNoSuchConnection() {
        assertThatThrownBy(() -> check.check(2, 5)).isInstanceOf(EntityNotFoundException.class);
    }
}

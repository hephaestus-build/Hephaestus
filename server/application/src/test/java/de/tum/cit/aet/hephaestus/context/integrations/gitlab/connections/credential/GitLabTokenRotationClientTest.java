package de.tum.cit.aet.hephaestus.context.integrations.gitlab.connections.credential;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;

import de.tum.cit.aet.hephaestus.context.connections.connection.StoredCredentials;
import de.tum.cit.aet.hephaestus.context.connections.integrations.ProviderReply;
import de.tum.cit.aet.hephaestus.context.integrations.gitlab.connections.client.GitLabCallsFixture;
import de.tum.cit.aet.hephaestus.context.integrations.gitlab.connections.credential.GitLabTokenRotationClient.Credentials;
import de.tum.cit.aet.hephaestus.context.integrations.gitlab.connections.credential.GitLabTokenRotationClient.RotatedToken;
import de.tum.cit.aet.hephaestus.context.integrations.gitlab.connections.credential.GitLabTokenRotationClient.TokenInfo;
import de.tum.cit.aet.hephaestus.testconfig.BaseUnitTest;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.CancellationException;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.web.reactive.function.client.ClientResponse;
import org.springframework.web.reactive.function.client.WebClientResponseException;
import reactor.core.publisher.Mono;

@Tag("unit")
class GitLabTokenRotationClientTest extends BaseUnitTest {

    private static final Credentials CREDENTIALS = new Credentials(1L, "https://gitlab.com", "glpat-test-token");
    private static final LocalDate EXPIRY = LocalDate.of(2026, 9, 1);

    private final List<String> asked = new ArrayList<>();
    private HttpStatus status = HttpStatus.OK;
    private String body = "{}";

    private final GitLabTokenRotationClient client = new GitLabTokenRotationClient(GitLabCallsFixture.answeredBy(
            mock(StoredCredentials.class),
            request -> Mono.fromSupplier(() -> {
                asked.add(request.method() + " " + request.url() + " "
                        + request.headers().getFirst(HttpHeaders.AUTHORIZATION));
                return ClientResponse.create(status)
                        .header(HttpHeaders.CONTENT_TYPE, "application/json")
                        .body(body)
                        .build();
            })));

    @Nested
    class Probe {

        @Test
        void shouldReturnTheActingUserAndExpiryFromOneTokenRead() {
            body = """
                    {"id":123,"user_id":456,"name":"my-token","expires_at":"2026-06-01"}""";

            TokenInfo result = client.probe(CREDENTIALS);

            assertThat(result).isEqualTo(new TokenInfo(123L, 456L, LocalDate.of(2026, 6, 1)));
            assertThat(asked)
                    .containsExactly(
                            "GET https://gitlab.com/api/v4/personal_access_tokens/self Bearer glpat-test-token");
        }

        @Test
        void shouldHandleNullExpiry() {
            body = """
                    {"id":123,"user_id":456,"expires_at":null}""";

            assertThat(client.probe(CREDENTIALS)).isEqualTo(new TokenInfo(123L, 456L, null));
        }

        @ParameterizedTest
        @ValueSource(
                strings = {
                    "",
                    "\"user_id\":0,",
                    "\"user_id\":-1,",
                    "\"user_id\":25.5,",
                    "\"user_id\":\"12\",",
                    "\"user_id\":true,"
                })
        void shouldRejectAnUnknownActingUserInsteadOfUsingTheTokenId(String user) {
            body = "{\"id\":123," + user + "\"expires_at\":\"2026-06-01\"}";

            assertThatThrownBy(() -> client.probe(CREDENTIALS)).isInstanceOf(IllegalStateException.class);
        }

        @Test
        void shouldThrowOn401() {
            status = HttpStatus.UNAUTHORIZED;

            assertThatThrownBy(() -> client.probe(CREDENTIALS)).isInstanceOf(WebClientResponseException.class);
        }

        @Test
        void shouldAskNothingWhileTheTokenIsLimited() {
            status = HttpStatus.TOO_MANY_REQUESTS;
            assertThatThrownBy(() -> client.probe(CREDENTIALS)).isInstanceOf(ProviderReply.ThrottleException.class);
            status = HttpStatus.OK;

            assertThatThrownBy(() -> client.probe(CREDENTIALS)).isInstanceOf(ProviderReply.ThrottleException.class);

            assertThat(asked).hasSize(1);
        }
    }

    @Nested
    class RotateToken {

        @Test
        void shouldRotateToken() {
            body = """
                    {"token":"glpat-new-rotated-token","expires_at":"2026-08-31"}""";

            RotatedToken result = client.rotateToken(CREDENTIALS, EXPIRY);

            assertThat(result).isEqualTo(new RotatedToken("glpat-new-rotated-token", LocalDate.of(2026, 8, 31)));
            assertThat(asked)
                    .containsExactly(
                            "POST https://gitlab.com/api/v4/personal_access_tokens/self/rotate Bearer glpat-test-token");
        }

        @ParameterizedTest
        @ValueSource(strings = {"{\"token\":null}", "{\"token\":\" \"}", "{}"})
        void shouldThrowWhenResponseMissingToken(String answer) {
            body = answer;

            assertThatThrownBy(() -> client.rotateToken(CREDENTIALS, EXPIRY))
                    .isInstanceOf(IllegalStateException.class)
                    .hasMessageContaining("missing 'token' field");
        }

        /** A second rotation with a token that GitLab already ended ends the whole family of the token. */
        @ParameterizedTest
        @ValueSource(ints = {403, 502, 503})
        void shouldSendARotationOnce(int refusal) {
            status = HttpStatus.valueOf(refusal);

            assertThatThrownBy(() -> client.rotateToken(CREDENTIALS, EXPIRY))
                    .isInstanceOf(WebClientResponseException.class);

            assertThat(asked).hasSize(1);
        }
    }

    @Nested
    class UserType {

        @ParameterizedTest
        @CsvSource({"PROJECT_BOT, true", "HUMAN, false", "SERVICE_ACCOUNT, false", "A_TYPE_OF_TOMORROW, false"})
        void shouldKnowOnlyTheBotOfAGroupOrProjectTokenAsOne(String type, boolean projectBot) {
            body = "{\"data\":{\"currentUser\":{\"type\":\"" + type + "\"}}}";

            assertThat(client.belongsToProjectBot(CREDENTIALS)).isEqualTo(projectBot);

            assertThat(asked).containsExactly("POST https://gitlab.com/api/graphql Bearer glpat-test-token");
        }

        /** The second answer is the one of a GitLab before 17.7, which does not know the field. */
        @ParameterizedTest
        @ValueSource(
                strings = {
                    "{\"data\":{\"currentUser\":null}}",
                    "{\"errors\":[{\"message\":\"Field 'type' doesn't exist on type 'CurrentUser'\"}]}"
                })
        void shouldNotGuessWhenGitLabNamesNoType(String answer) {
            body = answer;

            assertThatThrownBy(() -> client.belongsToProjectBot(CREDENTIALS)).isInstanceOf(RuntimeException.class);
        }
    }

    @Nested
    class RevokeToken {

        @Test
        void shouldRevokeTheTokenThatItSends() {
            status = HttpStatus.NO_CONTENT;
            body = "";

            assertThat(client.revokeToken(CREDENTIALS, operation -> {})).isTrue();

            assertThat(asked)
                    .containsExactly(
                            "DELETE https://gitlab.com/api/v4/personal_access_tokens/self Bearer glpat-test-token");
        }

        @ParameterizedTest
        @ValueSource(ints = {400, 401, 403, 502, 503})
        void shouldSendARevocationOnce(int refusal) {
            status = HttpStatus.valueOf(refusal);

            assertThatThrownBy(() -> client.revokeToken(CREDENTIALS, operation -> {}))
                    .isInstanceOf(WebClientResponseException.class);

            assertThat(asked).hasSize(1);
        }

        @Test
        void shouldSendNothingWithoutAPermit() {
            assertThatThrownBy(() -> client.revokeToken(CREDENTIALS, operation -> {
                        throw new CancellationException();
                    }))
                    .isInstanceOf(CancellationException.class);

            assertThat(asked).isEmpty();
        }
    }

    @Nested
    class RecordToString {

        @Test
        void tokenInfoToString() {
            TokenInfo info = new TokenInfo(1L, 93L, LocalDate.of(2026, 1, 1));
            assertThat(info.toString()).doesNotContain("actingUserId", "93");
        }

        @Test
        void rotatedTokenToString() {
            RotatedToken token = new RotatedToken("glpat-secret", LocalDate.of(2026, 1, 1));
            assertThat(token.toString()).doesNotContain("glpat-secret");
        }
    }
}

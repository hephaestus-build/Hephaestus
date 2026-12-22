package de.tum.cit.aet.hephaestus.connections.provider.gitlab.credential;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.doReturn;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import de.tum.cit.aet.hephaestus.connections.provider.gitlab.credential.GitLabTokenRotationClient.RotatedToken;
import de.tum.cit.aet.hephaestus.connections.provider.gitlab.credential.GitLabTokenRotationClient.TokenInfo;
import de.tum.cit.aet.hephaestus.testconfig.BaseUnitTest;
import java.nio.charset.StandardCharsets;
import java.time.LocalDate;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.springframework.core.ParameterizedTypeReference;
import org.springframework.http.HttpHeaders;
import org.springframework.web.reactive.function.client.WebClient;
import org.springframework.web.reactive.function.client.WebClient.RequestBodySpec;
import org.springframework.web.reactive.function.client.WebClient.RequestBodyUriSpec;
import org.springframework.web.reactive.function.client.WebClient.RequestHeadersSpec;
import org.springframework.web.reactive.function.client.WebClient.RequestHeadersUriSpec;
import org.springframework.web.reactive.function.client.WebClient.ResponseSpec;
import org.springframework.web.reactive.function.client.WebClientResponseException;
import reactor.core.publisher.Mono;

@Tag("unit")
class GitLabTokenRotationClientTest extends BaseUnitTest {

    private WebClient mockWebClient;
    private GitLabTokenRotationClient rotationClient;

    private static final Long SCOPE_ID = 1L;
    private static final String SERVER_URL = "https://gitlab.com";
    private static final String TOKEN = "glpat-test-token";

    private static final GitLabTokenRotationClient.Credentials CREDENTIALS =
            new GitLabTokenRotationClient.Credentials(SCOPE_ID, SERVER_URL, TOKEN);

    @BeforeEach
    void setUp() {
        mockWebClient = mock(WebClient.class);
        WebClient.Builder builder = mock(WebClient.Builder.class);
        when(builder.build()).thenReturn(mockWebClient);

        rotationClient = new GitLabTokenRotationClient(() -> builder);
    }

    @Nested
    class Probe {

        @Test
        @SuppressWarnings("unchecked")
        void shouldReturnTheActingUserAndExpiryFromOneTokenRead() {
            RequestHeadersUriSpec<?> uriSpec = mock(RequestHeadersUriSpec.class);
            RequestHeadersSpec<?> headersSpec = mock(RequestHeadersSpec.class);
            ResponseSpec responseSpec = mock(ResponseSpec.class);

            doReturn(uriSpec).when(mockWebClient).get();
            doReturn(headersSpec).when(uriSpec).uri(anyString());
            doReturn(headersSpec).when(headersSpec).header(anyString(), anyString());
            when(headersSpec.retrieve()).thenReturn(responseSpec);
            when(responseSpec.bodyToMono(any(ParameterizedTypeReference.class)))
                    .thenReturn(Mono.just(
                            Map.of("id", 123, "user_id", 456L, "name", "my-token", "expires_at", "2026-06-01")));

            TokenInfo result = rotationClient.probe(CREDENTIALS);

            assertThat(result.id()).isEqualTo(123L);
            assertThat(result.actingUserId()).isEqualTo(456L);
            assertThat(result.expiresAt()).isEqualTo(LocalDate.of(2026, 6, 1));
        }

        @Test
        @SuppressWarnings("unchecked")
        void shouldHandleNullExpiry() {
            RequestHeadersUriSpec<?> uriSpec = mock(RequestHeadersUriSpec.class);
            RequestHeadersSpec<?> headersSpec = mock(RequestHeadersSpec.class);
            ResponseSpec responseSpec = mock(ResponseSpec.class);

            doReturn(uriSpec).when(mockWebClient).get();
            doReturn(headersSpec).when(uriSpec).uri(anyString());
            doReturn(headersSpec).when(headersSpec).header(anyString(), anyString());
            when(headersSpec.retrieve()).thenReturn(responseSpec);

            // expires_at can be null for non-expiring tokens
            Map<String, Object> responseMap = new HashMap<>();
            responseMap.put("id", 123);
            responseMap.put("user_id", 456);
            responseMap.put("expires_at", null);

            when(responseSpec.bodyToMono(any(ParameterizedTypeReference.class))).thenReturn(Mono.just(responseMap));

            TokenInfo result = rotationClient.probe(CREDENTIALS);

            assertThat(result.actingUserId()).isEqualTo(456L);
            assertThat(result.expiresAt()).isNull();
        }

        @Test
        @SuppressWarnings("unchecked")
        void shouldRejectAnUnknownActingUserInsteadOfUsingTheTokenId() {
            RequestHeadersUriSpec<?> uriSpec = mock(RequestHeadersUriSpec.class);
            RequestHeadersSpec<?> headersSpec = mock(RequestHeadersSpec.class);
            ResponseSpec response = mock(ResponseSpec.class);
            doReturn(uriSpec).when(mockWebClient).get();
            doReturn(headersSpec).when(uriSpec).uri(anyString());
            doReturn(headersSpec).when(headersSpec).header(anyString(), anyString());
            when(headersSpec.retrieve()).thenReturn(response);
            var body = new HashMap<String, Object>();
            body.put("id", 123);
            body.put("expires_at", "2026-06-01");
            when(response.bodyToMono(any(ParameterizedTypeReference.class))).thenReturn(Mono.just(body));
            assertThatThrownBy(() -> rotationClient.probe(CREDENTIALS)).isInstanceOf(IllegalStateException.class);
            for (Object invalid : List.of(0, -1, 25.5, "12", true)) {
                body.put("user_id", invalid);
                assertThatThrownBy(() -> rotationClient.probe(CREDENTIALS)).isInstanceOf(IllegalStateException.class);
            }
        }

        @Test
        @SuppressWarnings("unchecked")
        void shouldThrowOn401() {
            RequestHeadersUriSpec<?> uriSpec = mock(RequestHeadersUriSpec.class);
            RequestHeadersSpec<?> headersSpec = mock(RequestHeadersSpec.class);

            doReturn(uriSpec).when(mockWebClient).get();
            doReturn(headersSpec).when(uriSpec).uri(anyString());
            doReturn(headersSpec).when(headersSpec).header(anyString(), anyString());
            when(headersSpec.retrieve())
                    .thenThrow(WebClientResponseException.create(
                            401, "Unauthorized", HttpHeaders.EMPTY, new byte[0], StandardCharsets.UTF_8));

            assertThatThrownBy(() -> rotationClient.probe(CREDENTIALS)).isInstanceOf(WebClientResponseException.class);
        }
    }

    @Nested
    class RotateToken {

        @Test
        @SuppressWarnings("unchecked")
        void shouldRotateToken() {
            RequestBodyUriSpec bodyUriSpec = mock(RequestBodyUriSpec.class);
            RequestBodySpec bodySpec = mock(RequestBodySpec.class);
            ResponseSpec responseSpec = mock(ResponseSpec.class);

            when(mockWebClient.post()).thenReturn(bodyUriSpec);
            doReturn(bodySpec).when(bodyUriSpec).uri(anyString());
            doReturn(bodySpec).when(bodySpec).header(anyString(), anyString());
            doReturn(bodySpec).when(bodySpec).bodyValue(any());
            when(bodySpec.retrieve()).thenReturn(responseSpec);
            when(responseSpec.bodyToMono(any(ParameterizedTypeReference.class)))
                    .thenReturn(Mono.just(Map.of("token", "glpat-new-rotated-token", "expires_at", "2026-09-01")));

            RotatedToken result = rotationClient.rotateToken(CREDENTIALS, LocalDate.of(2026, 9, 1));

            assertThat(result.token()).isEqualTo("glpat-new-rotated-token");
            assertThat(result.expiresAt()).isEqualTo(LocalDate.of(2026, 9, 1));
        }

        @Test
        @SuppressWarnings("unchecked")
        void shouldThrowWhenResponseMissingToken() {
            RequestBodyUriSpec bodyUriSpec = mock(RequestBodyUriSpec.class);
            RequestBodySpec bodySpec = mock(RequestBodySpec.class);
            ResponseSpec responseSpec = mock(ResponseSpec.class);

            when(mockWebClient.post()).thenReturn(bodyUriSpec);
            doReturn(bodySpec).when(bodyUriSpec).uri(anyString());
            doReturn(bodySpec).when(bodySpec).header(anyString(), anyString());
            doReturn(bodySpec).when(bodySpec).bodyValue(any());
            when(bodySpec.retrieve()).thenReturn(responseSpec);

            Map<String, Object> responseMap = new HashMap<>();
            responseMap.put("token", null);
            responseMap.put("expires_at", "2026-09-01");

            when(responseSpec.bodyToMono(any(ParameterizedTypeReference.class))).thenReturn(Mono.just(responseMap));

            assertThatThrownBy(() -> rotationClient.rotateToken(CREDENTIALS, LocalDate.of(2026, 9, 1)))
                    .isInstanceOf(IllegalStateException.class)
                    .hasMessageContaining("missing 'token' field");
        }

        @Test
        @DisplayName("should throw on 403 (insufficient scope)")
        @SuppressWarnings("unchecked")
        void shouldThrowOn403() {
            RequestBodyUriSpec bodyUriSpec = mock(RequestBodyUriSpec.class);
            RequestBodySpec bodySpec = mock(RequestBodySpec.class);

            when(mockWebClient.post()).thenReturn(bodyUriSpec);
            doReturn(bodySpec).when(bodyUriSpec).uri(anyString());
            doReturn(bodySpec).when(bodySpec).header(anyString(), anyString());
            doReturn(bodySpec).when(bodySpec).bodyValue(any());
            when(bodySpec.retrieve())
                    .thenThrow(WebClientResponseException.create(
                            403, "Forbidden", HttpHeaders.EMPTY, new byte[0], StandardCharsets.UTF_8));

            assertThatThrownBy(() -> rotationClient.rotateToken(CREDENTIALS, LocalDate.of(2026, 9, 1)))
                    .isInstanceOf(WebClientResponseException.class);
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

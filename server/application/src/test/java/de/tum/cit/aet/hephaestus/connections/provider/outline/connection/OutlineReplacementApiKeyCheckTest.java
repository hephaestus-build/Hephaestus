package de.tum.cit.aet.hephaestus.connections.provider.outline.connection;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.when;

import de.tum.cit.aet.hephaestus.accounts.identity.spi.IntegrationKind;
import de.tum.cit.aet.hephaestus.connections.provider.ProviderReply.ThrottleException;
import de.tum.cit.aet.hephaestus.connections.provider.WorkspaceConnectionRef;
import de.tum.cit.aet.hephaestus.connections.provider.outline.OutlineApiException;
import de.tum.cit.aet.hephaestus.connections.provider.outline.client.OutlineApiClient.OutlineIdentity;
import de.tum.cit.aet.hephaestus.connections.provider.outline.credential.OutlineApiKeyClient;
import de.tum.cit.aet.hephaestus.testconfig.BaseUnitTest;
import java.time.Instant;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.web.reactive.function.client.WebClientResponseException;
import org.springframework.web.server.ResponseStatusException;

@ExtendWith(MockitoExtension.class)
class OutlineReplacementApiKeyCheckTest extends BaseUnitTest {

    private static final String SERVER_URL = "https://outline.example.com";

    @Mock
    private OutlineApiKeyClient outline;

    private OutlineReplacementApiKeyCheck check;

    @BeforeEach
    void setUp() {
        check = new OutlineReplacementApiKeyCheck(outline);
    }

    private void requireAccess() {
        check.requireAccess(
                new WorkspaceConnectionRef(IntegrationKind.OUTLINE, 7L, "team-1", 11L), SERVER_URL, null, "ol_new");
    }

    @Test
    void shouldAcceptAKeyOfTheConnectedTeam() {
        when(outline.validateToken(SERVER_URL, "ol_new")).thenReturn(new OutlineIdentity("team-1", "Acme", "user-1"));

        assertThatCode(this::requireAccess).doesNotThrowAnyException();
    }

    @Test
    void shouldKeepTheStoredKeyWhileOutlineLimitsTheCheck() {
        when(outline.validateToken(SERVER_URL, "ol_new"))
                .thenThrow(new ThrottleException(Instant.parse("2026-12-22T12:00:00Z")));

        assertRefused(
                HttpStatus.BAD_GATEWAY,
                "Outline did not confirm this key, so Hephaestus kept the stored one. Try again in a moment.");
    }

    @Test
    void shouldRefuseAKeyOfAnotherTeam() {
        when(outline.validateToken(SERVER_URL, "ol_new")).thenReturn(new OutlineIdentity("team-2", "Other", "user-2"));

        assertRefused(
                HttpStatus.UNPROCESSABLE_CONTENT,
                "This key belongs to another Outline workspace. Use a key of the connected Outline workspace.");
    }

    @ParameterizedTest
    @CsvSource({
        "401, UNPROCESSABLE_CONTENT, Outline does not accept this key. Check that you copied all of it.",
        "403, UNPROCESSABLE_CONTENT, Outline refused this key for reading. Give the key read access to the API.",
        "500, BAD_GATEWAY, 'Outline did not confirm this key, so Hephaestus kept the stored one. Try again in a moment.'",
    })
    void shouldSayWhatOutlineAnswered(int status, HttpStatus answer, String reason) {
        when(outline.validateToken(SERVER_URL, "ol_new"))
                .thenThrow(new OutlineApiException(
                        "Outline /api/auth.info failed",
                        WebClientResponseException.create(status, "refused", HttpHeaders.EMPTY, new byte[0], null)));

        assertRefused(answer, reason);
    }

    /** A connection that fails before an answer says nothing about the key. */
    @Test
    void shouldNotBlameTheKeyWhenOutlineDoesNotAnswer() {
        when(outline.validateToken(SERVER_URL, "ol_new")).thenThrow(new OutlineApiException("timed out"));

        assertRefused(
                HttpStatus.BAD_GATEWAY,
                "Outline did not confirm this key, so Hephaestus kept the stored one. Try again in a moment.");
    }

    private void assertRefused(HttpStatus status, String reason) {
        assertThatThrownBy(this::requireAccess).isInstanceOfSatisfying(ResponseStatusException.class, refusal -> {
            assertThat(refusal.getStatusCode()).isEqualTo(status);
            assertThat(refusal.getReason()).isEqualTo(reason);
        });
    }
}

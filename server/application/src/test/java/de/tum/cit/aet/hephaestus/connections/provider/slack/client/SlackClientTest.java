package de.tum.cit.aet.hephaestus.connections.provider.slack.client;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import de.tum.cit.aet.hephaestus.connections.provider.CredentialBundle.BearerToken;
import de.tum.cit.aet.hephaestus.connections.provider.slack.SlackCalls.Call;
import de.tum.cit.aet.hephaestus.connections.provider.slack.SlackCalls.Grant;
import de.tum.cit.aet.hephaestus.connections.provider.slack.SlackCalls.NotConnected;
import de.tum.cit.aet.hephaestus.connections.provider.slack.credential.SlackGrants;
import de.tum.cit.aet.hephaestus.connections.provider.slack.credential.SlackTokenAnswer;
import de.tum.cit.aet.hephaestus.connections.provider.slack.credential.SlackTokenAnswers;
import de.tum.cit.aet.hephaestus.testconfig.BaseUnitTest;
import java.util.Optional;
import mockwebserver3.MockResponse;
import mockwebserver3.MockWebServer;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

class SlackClientTest extends BaseUnitTest {
    private static final Grant GRANT = new Grant(7L, 42L, "T1", 3L);
    private static final Call<Boolean> PAGE = methods ->
            methods.conversationsHistory(request -> request.channel("C1")).isOk();

    private final SlackGrants grants = mock(SlackGrants.class);
    private final SlackTokenAnswers answers = mock(SlackTokenAnswers.class);
    private MockWebServer api;
    private SlackClient calls;

    @BeforeEach
    void setUp() throws Exception {
        api = new MockWebServer();
        api.start();
        calls = new SlackClient(new SlackProperties(api.url("/").toString()), grants, answers);
    }

    @AfterEach
    void tearDown() {
        calls.close();
        api.close();
    }

    @Test
    void shouldReadTheTokenAgainForEachPageAndSendNothingAfterTheConnectionEnded() throws Exception {
        api.enqueue(answer("{\"ok\":true}"));
        api.enqueue(answer("{\"ok\":true}"));
        when(grants.token(GRANT))
                .thenReturn(token("xoxb-first"))
                .thenReturn(token("xoxb-second"))
                .thenReturn(Optional.empty());

        assertThat(calls.read(GRANT, PAGE)).isTrue();
        assertThat(calls.read(GRANT, PAGE)).isTrue();
        assertThatThrownBy(() -> calls.read(GRANT, PAGE)).isInstanceOf(NotConnected.class);

        assertThat(api.getRequestCount()).isEqualTo(2);
        assertThat(api.takeRequest().getHeaders().get("Authorization")).isEqualTo("Bearer xoxb-first");
        assertThat(api.takeRequest().getHeaders().get("Authorization")).isEqualTo("Bearer xoxb-second");
    }

    @Test
    void shouldTellTheConnectionWhatSlackSaysAboutTheTokenOfTheCall() throws Exception {
        api.enqueue(answer("{\"ok\":false,\"error\":\"token_revoked\"}"));
        when(grants.token(GRANT)).thenReturn(token("xoxb-first"));

        assertThat(calls.read(GRANT, PAGE)).isFalse();

        verify(answers).answered(7L, "xoxb-first", SlackTokenAnswer.ENDED);
    }

    @Test
    void shouldTellTheConnectionNothingAboutTheTokenOfARestore() throws Exception {
        api.enqueue(answer("{\"ok\":false,\"error\":\"token_revoked\"}"));
        when(grants.tokenForRestore(GRANT)).thenReturn(token("xoxb-first"));

        assertThat(calls.readForRestore(GRANT, PAGE)).isFalse();

        verifyNoInteractions(answers);
    }

    private static Optional<BearerToken> token(String value) {
        return Optional.of(new BearerToken(value, null));
    }

    private static MockResponse answer(String body) {
        return new MockResponse.Builder()
                .addHeader("Content-Type", "application/json")
                .body(body)
                .build();
    }
}

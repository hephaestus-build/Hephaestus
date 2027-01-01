package de.tum.cit.aet.hephaestus.accounts.signin.webauthn;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import de.tum.cit.aet.hephaestus.platform.audit.auth.AuthEvent;
import de.tum.cit.aet.hephaestus.platform.audit.auth.AuthEventData;
import de.tum.cit.aet.hephaestus.platform.audit.auth.AuthEventLogger;
import de.tum.cit.aet.hephaestus.platform.audit.auth.AuthEventWriter;
import de.tum.cit.aet.hephaestus.testconfig.ApplicationAdvices;
import de.tum.cit.aet.hephaestus.testconfig.BaseUnitTest;
import java.util.Objects;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.mockito.ArgumentCaptor;
import org.springframework.http.MediaType;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.security.oauth2.server.resource.authentication.JwtAuthenticationToken;

class PasskeyExceptionHandlerTest extends BaseUnitTest {

    @BeforeEach
    void signIn() {
        SecurityContextHolder.getContext()
                .setAuthentication(new JwtAuthenticationToken(Jwt.withTokenValue("token")
                        .header("alg", "none")
                        .subject("7")
                        .build()));
    }

    @AfterEach
    void signOut() {
        SecurityContextHolder.clearContext();
    }

    @ParameterizedTest
    @ValueSource(strings = {"{\"challengeId\":", "{\"challengeId\":\"not a UUID\",\"credentialJson\":\"{}\"}"})
    void shouldAuditAPasskeyResponseThatCannotBeRead(String body) throws Exception {
        var service = mock(PasskeyService.class);
        var mvc = ApplicationAdvices.mvc(null, new PasskeyController(service, mock(PasskeyChallengeStore.class)));
        var writer = mock(AuthEventWriter.class);
        var audit = Objects.requireNonNull(mvc.getDispatcherServlet().getWebApplicationContext())
                .getBean(AuthEventLogger.class);
        when(audit.event(AuthEvent.EventType.PASSKEY_VERIFIED, AuthEvent.Result.FAILURE))
                .thenReturn(new AuthEventLogger(writer, _ -> null)
                        .event(AuthEvent.EventType.PASSKEY_VERIFIED, AuthEvent.Result.FAILURE));

        mvc.perform(post("/user/passkeys/verification")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(body))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.detail").value("The passkey response is not valid. Start again."));

        var recorded = ArgumentCaptor.forClass(AuthEventData.class);
        verify(writer).write(recorded.capture());
        assertThat(recorded.getValue().accountId()).isEqualTo(7L);
        assertThat(recorded.getValue().failureReason()).isEqualTo("invalid_passkey_response");
        verifyNoInteractions(service);
    }
}

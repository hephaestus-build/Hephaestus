package de.tum.cit.aet.hephaestus.accounts.sessions.clientsession;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import de.tum.cit.aet.hephaestus.accounts.sessions.auth.AuthPropertiesFixture;
import de.tum.cit.aet.hephaestus.accounts.sessions.jwt.RevocationAwareJwtDecoder;
import de.tum.cit.aet.hephaestus.testconfig.BaseUnitTest;
import java.time.Clock;
import org.junit.jupiter.api.Test;
import org.springframework.security.oauth2.jwt.BadJwtException;
import org.springframework.security.oauth2.jwt.JwtException;

/** A host drops its session on a 401, so only a bad token may answer one (ADR 0175 rule 4). */
class ClientHostSessionsTest extends BaseUnitTest {

    private final RevocationAwareJwtDecoder hostDecoder = mock(RevocationAwareJwtDecoder.class);

    @Test
    void shouldAnswerNoSessionWhenTheTokenIsBad() {
        when(hostDecoder.decode("token")).thenThrow(new BadJwtException("token has been revoked"));

        assertThat(sessions().verify("token")).isEmpty();
    }

    @Test
    void shouldFailTheRequestWhenTheRevocationLookupFails() {
        when(hostDecoder.decode("token")).thenThrow(new JwtException("revocation check failed"));

        assertThatThrownBy(() -> sessions().verify("token")).isExactlyInstanceOf(JwtException.class);
    }

    private ClientHostSessions sessions() {
        var webApp = mock(RevocationAwareJwtDecoder.class);
        when(webApp.forAudience(any())).thenReturn(hostDecoder);
        return new ClientHostSessions(
                mock(ClientSessionService.class),
                mock(ClientSessionRepository.class),
                webApp,
                AuthPropertiesFixture.defaults(),
                Clock.systemUTC());
    }
}

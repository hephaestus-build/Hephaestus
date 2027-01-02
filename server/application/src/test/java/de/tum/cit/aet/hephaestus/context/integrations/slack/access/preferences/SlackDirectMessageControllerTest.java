package de.tum.cit.aet.hephaestus.context.integrations.slack.access.preferences;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import de.tum.cit.aet.hephaestus.testconfig.BaseUnitTest;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpStatus;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.core.context.SecurityContextImpl;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.security.oauth2.server.resource.authentication.JwtAuthenticationToken;
import org.springframework.web.server.ResponseStatusException;

class SlackDirectMessageControllerTest extends BaseUnitTest {
    @Test
    void shouldGiveTheChoiceOnlyToAPersonInTheBrowser() {
        var installed = Jwt.withTokenValue("installed-client")
                .header("alg", "none")
                .subject("7")
                .claim("sid", UUID.randomUUID().toString())
                .build();
        SecurityContextHolder.setContext(new SecurityContextImpl(new JwtAuthenticationToken(installed)));

        assertThatThrownBy(SlackDirectMessageController::owner)
                .isInstanceOfSatisfying(
                        ResponseStatusException.class,
                        refused -> assertThat(refused.getStatusCode()).isEqualTo(HttpStatus.FORBIDDEN));

        var browser = Jwt.withTokenValue("browser")
                .header("alg", "none")
                .subject("7")
                .claim("jti", UUID.randomUUID().toString())
                .build();
        SecurityContextHolder.setContext(new SecurityContextImpl(new JwtAuthenticationToken(browser)));
        try {
            assertThat(SlackDirectMessageController.owner()).isEqualTo(7);
        } finally {
            SecurityContextHolder.clearContext();
        }
    }
}

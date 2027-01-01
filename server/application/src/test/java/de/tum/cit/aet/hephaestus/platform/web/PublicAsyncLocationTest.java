package de.tum.cit.aet.hephaestus.platform.web;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.argThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import de.tum.cit.aet.hephaestus.accounts.privacy.export.AccountExport;
import de.tum.cit.aet.hephaestus.accounts.privacy.export.AccountExportService;
import de.tum.cit.aet.hephaestus.accounts.privacy.web.AccountExportController;
import de.tum.cit.aet.hephaestus.accounts.sessions.auth.AuthPropertiesFixture;
import de.tum.cit.aet.hephaestus.platform.security.PublicApiUrls;
import de.tum.cit.aet.hephaestus.testconfig.BaseUnitTest;
import java.net.URI;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpStatus;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.security.oauth2.server.resource.authentication.JwtAuthenticationToken;
import org.springframework.web.context.request.RequestContextHolder;
import org.springframework.web.context.request.ServletRequestAttributes;

class PublicAsyncLocationTest extends BaseUnitTest {
    @BeforeEach
    void authenticateOnWorkspaceHost() {
        var jwt = Jwt.withTokenValue("test-token")
                .header("alg", "none")
                .subject("41")
                .claim("jti", "00000000-0000-0000-0000-000000000041")
                .build();
        SecurityContextHolder.getContext().setAuthentication(new JwtAuthenticationToken(jwt));
        var request = new MockHttpServletRequest();
        request.setScheme("https");
        request.setServerName("workspace.example.test");
        request.addHeader("X-Forwarded-Host", "other.example.test");
        request.addHeader("X-Forwarded-Prefix", "/api");
        RequestContextHolder.setRequestAttributes(new ServletRequestAttributes(request));
    }

    @AfterEach
    void clearRequest() {
        SecurityContextHolder.clearContext();
        RequestContextHolder.resetRequestAttributes();
    }

    @Test
    void shouldPublishTheExportStatusOnTheConfiguredApiOrigin() {
        var service = mock(AccountExportService.class);
        var export = new AccountExport();
        export.setId(13L);
        export.setAccountId(41L);
        when(service.requestExport(argThat(act -> act.account() == 41L))).thenReturn(export);
        var controller = new AccountExportController(service, urls());

        var response = controller.requestExport();

        assertThat(response.getStatusCode()).isEqualTo(HttpStatus.ACCEPTED);
        assertThat(response.getHeaders().getLocation())
                .isEqualTo(URI.create("https://public.example.test/api/user/exports/13"));
        assertThat(response.getBody())
                .isNotNull()
                .satisfies(body -> assertThat(body.id()).isEqualTo(13L));
    }

    private static PublicApiUrls urls() {
        return new PublicApiUrls(AuthPropertiesFixture.withIssuer(URI.create("https://public.example.test")));
    }
}

package de.tum.cit.aet.hephaestus.accounts.account.web;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import de.tum.cit.aet.hephaestus.accounts.identities.provider.LoginProvider;
import de.tum.cit.aet.hephaestus.accounts.sessions.auth.AuthPropertiesFixture;
import de.tum.cit.aet.hephaestus.accounts.signin.provider.LoginProviderDependents;
import de.tum.cit.aet.hephaestus.accounts.signin.provider.LoginProviderService;
import de.tum.cit.aet.hephaestus.accounts.signin.web.LoginProviderAdminController;
import de.tum.cit.aet.hephaestus.platform.security.PublicApiUrls;
import de.tum.cit.aet.hephaestus.testconfig.BaseUnitTest;
import java.util.List;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.web.context.request.RequestContextHolder;
import org.springframework.web.context.request.ServletRequestAttributes;

/** The admin view and OAuth registration share the configured API origin, independent of request headers. */
class LoginProviderAdminControllerCallbackTest extends BaseUnitTest {

    @AfterEach
    void clearRequestContext() {
        RequestContextHolder.resetRequestAttributes();
    }

    @Test
    void shouldShowConfiguredCallbackWithApiPrefixWhenRequestUsesTenantHost() {
        String redirectUri = redirectUri();
        assertThat(redirectUri).isEqualTo("http://localhost:8080/api/login/oauth2/code/github");
    }

    private static String redirectUri() {
        LoginProviderService service = mock(LoginProviderService.class);
        when(service.listAll()).thenReturn(List.of(provider()));
        var controller = new LoginProviderAdminController(
                service,
                mock(LoginProviderDependents.class),
                AuthPropertiesFixture.defaults(),
                new PublicApiUrls(AuthPropertiesFixture.defaults()));

        MockHttpServletRequest request = new MockHttpServletRequest();
        request.setScheme("https");
        request.setServerName("tenant.hephaestus.example");
        request.addHeader("X-Forwarded-Host", "evil.example");
        request.setServerPort(443);
        RequestContextHolder.setRequestAttributes(new ServletRequestAttributes(request));

        var body = controller.list().getBody();
        assertThat(body).isNotNull();
        return body.getFirst().redirectUri();
    }

    private static LoginProvider provider() {
        LoginProvider p = new LoginProvider();
        p.setRegistrationId("github");
        p.setType(LoginProvider.ProviderType.GITHUB);
        p.setDisplayName("GitHub");
        p.setBaseUrl("https://github.com");
        p.setScopes("read:user");
        p.setEnabled(true);
        return p;
    }
}

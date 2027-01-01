package de.tum.cit.aet.hephaestus.accounts.privacy.consent;

import static org.assertj.core.api.Assertions.assertThat;

import de.tum.cit.aet.hephaestus.testconfig.BaseUnitTest;
import org.junit.jupiter.api.Test;

class ConsentGateInterceptorTest extends BaseUnitTest {

    @Test
    void shouldAllowOnlyExactBootstrapEndpoints() {
        assertThat(ConsentGateInterceptor.isAllowedBeforeConsent("GET", "/user/consent"))
                .isTrue();
        assertThat(ConsentGateInterceptor.isAllowedBeforeConsent("PUT", "/user/consent"))
                .isTrue();
        assertThat(ConsentGateInterceptor.isAllowedBeforeConsent("POST", "/auth/logout"))
                .isTrue();
        assertThat(ConsentGateInterceptor.isAllowedBeforeConsent("DELETE", "/user"))
                .isTrue();
        assertThat(ConsentGateInterceptor.isAllowedBeforeConsent("GET", "/auth/client/configuration"))
                .isTrue();
        assertThat(ConsentGateInterceptor.isAllowedBeforeConsent("GET", "/auth/dev-login/client"))
                .isTrue();
        assertThat(ConsentGateInterceptor.isAllowedBeforeConsent("POST", "/auth/dev-login"))
                .isTrue();
        assertThat(ConsentGateInterceptor.isAllowedBeforeConsent("POST", "/browser-faults"))
                .isTrue();
        assertThat(ConsentGateInterceptor.isAllowedBeforeConsent("POST", "/web-vitals"))
                .isFalse();
        assertThat(ConsentGateInterceptor.isAllowedBeforeConsent("POST", "/auth/client/token"))
                .isFalse();
        assertThat(ConsentGateInterceptor.isAllowedBeforeConsent("GET", "/workspaces"))
                .isFalse();
        assertThat(ConsentGateInterceptor.isAllowedBeforeConsent("POST", "/auth/dev-login/client"))
                .isFalse();
        assertThat(ConsentGateInterceptor.isAllowedBeforeConsent("PUT", "/user"))
                .isFalse();
        assertThat(ConsentGateInterceptor.isAllowedBeforeConsent("PUT", "/user/consent/research"))
                .isFalse();
        assertThat(ConsentGateInterceptor.isAllowedBeforeConsent("GET", "/user/consent/../settings"))
                .isFalse();
    }

    @Test
    void shouldAllowOnlyTheHostPairingRefreshAndLogoutBeforeConsent() {
        assertThat(ConsentGateInterceptor.isAllowedBeforeConsent("POST", "/host/pairings"))
                .isTrue();
        assertThat(ConsentGateInterceptor.isAllowedBeforeConsent(
                        "POST", "/host/pairings/9f0f6c52-2b1f-4a4e-8d34-7f1d6b6a6a10/session"))
                .isTrue();
        assertThat(ConsentGateInterceptor.isAllowedBeforeConsent("POST", "/host/session/refresh"))
                .isTrue();
        assertThat(ConsentGateInterceptor.isAllowedBeforeConsent("POST", "/host/session/logout"))
                .isTrue();
        assertThat(ConsentGateInterceptor.isAllowedBeforeConsent("GET", "/host/workspaces"))
                .isFalse();
        assertThat(ConsentGateInterceptor.isAllowedBeforeConsent("GET", "/workspaces/course/host/practices"))
                .isFalse();
        assertThat(ConsentGateInterceptor.isAllowedBeforeConsent("POST", "/host/session/refresh/x"))
                .isFalse();
        assertThat(ConsentGateInterceptor.isAllowedBeforeConsent("POST", "/host/pairings/a/b/session"))
                .isFalse();
        assertThat(ConsentGateInterceptor.isAllowedBeforeConsent("GET", "/host/session/refresh"))
                .isFalse();
    }
}

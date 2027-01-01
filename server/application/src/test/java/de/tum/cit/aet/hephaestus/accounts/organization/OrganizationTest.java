package de.tum.cit.aet.hephaestus.accounts.organization;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import de.tum.cit.aet.hephaestus.platform.tenancy.OrganizationContext;
import java.io.IOException;
import java.net.URI;
import java.time.Duration;
import java.time.Instant;
import java.util.Optional;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpServletResponse;

@Tag("unit")
class OrganizationTest {
    private static final Instant NOW = Instant.parse("2026-01-01T00:00:00Z");
    private static final OrganizationContext FIRST = new OrganizationContext(1, "one.example.test", true);
    private static final OrganizationContext SECOND = new OrganizationContext(2, "two.example.test", false);

    @Test
    void enrollmentIsConfinedToASecondOrganizationAndRestoresTheInitiatingHost() {
        assertThatThrownBy(() -> SECOND.enrollFromFirstHost(OrganizationContext::current))
                .isInstanceOf(IllegalStateException.class);
        SECOND.bind()
                .run(() -> assertThatThrownBy(() -> FIRST.enrollFromFirstHost(OrganizationContext::current))
                        .isInstanceOf(IllegalStateException.class));
        FIRST.bind().run(() -> {
            assertThatThrownBy(() -> FIRST.enrollFromFirstHost(OrganizationContext::current))
                    .isInstanceOf(IllegalStateException.class);
            assertThat(SECOND.enrollFromFirstHost(OrganizationContext::current)).contains(SECOND);
            assertThatThrownBy(() -> SECOND.enrollFromFirstHost(() -> {
                        throw new IllegalArgumentException("Invalid registration");
                    }))
                    .isInstanceOf(IllegalArgumentException.class);
            assertThat(OrganizationContext.current()).contains(FIRST);
        });
    }

    @Test
    void firstOrganizationMustStayAvailable() {
        var organization = new Organization("School", FIRST.host(), true);
        assertThatThrownBy(organization::suspend).isInstanceOf(IllegalStateException.class);
        assertThatThrownBy(() -> organization.requestErasure(NOW)).isInstanceOf(IllegalStateException.class);
        assertThat(organization.getState()).isEqualTo(Organization.State.ACTIVE);
    }

    @Test
    void erasureRequiresSuspensionAndCanBeCancelledForThirtyDays() {
        var organization = new Organization("School", SECOND.host(), false);
        assertThatThrownBy(() -> organization.requestErasure(NOW)).isInstanceOf(IllegalStateException.class);
        assertThatThrownBy(organization::resume).isInstanceOf(IllegalStateException.class);
        organization.suspend();
        assertThatThrownBy(organization::suspend).isInstanceOf(IllegalStateException.class);
        assertThatThrownBy(() -> organization.cancelErasure(NOW)).isInstanceOf(IllegalStateException.class);
        organization.requestErasure(NOW);
        assertThatThrownBy(organization::suspend).isInstanceOf(IllegalStateException.class);
        var deadline = NOW.plus(Duration.ofDays(30));
        assertThat(organization.getEraseAfter()).isEqualTo(deadline);
        assertThatThrownBy(organization::resume).isInstanceOf(IllegalStateException.class);
        assertThatThrownBy(() -> organization.requestErasure(deadline)).isInstanceOf(IllegalStateException.class);
        organization.cancelErasure(deadline.minusSeconds(1));
        assertThat(organization.getState()).isEqualTo(Organization.State.SUSPENDED);
        assertThat(organization.getEraseAfter()).isNull();
        organization.resume();
        organization.suspend();
        organization.requestErasure(deadline);
        assertThatThrownBy(() -> organization.cancelErasure(deadline.plus(Duration.ofDays(30))))
                .isInstanceOf(IllegalStateException.class);
        assertThat(organization.getState()).isEqualTo(Organization.State.ERASING);
        assertThat(organization.getEraseAfter()).isEqualTo(deadline.plus(Duration.ofDays(30)));
    }

    @ParameterizedTest
    @ValueSource(
            strings = {
                "",
                " ",
                "https://a.example",
                "a.example:8080",
                "a.example/",
                "bad@a.example",
                "a.example.",
                "site.test?x",
                "#site",
                "x..org",
                "a.example\\other"
            })
    void refusesInvalidHosts(String host) {
        assertThatThrownBy(() -> new Organization("School", host, false)).isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    void unknownHostDoesNotReachAnyAuthenticationChain() throws Exception {
        var directory = mock(OrganizationDirectory.class);
        var request = new MockHttpServletRequest();
        request.setServerName("unknown.example.test");
        request.addHeader("X-Forwarded-Host", FIRST.host());
        var response = new MockHttpServletResponse();
        new OrganizationFilter(directory).doFilter(request, response, (req, res) -> {
            throw new AssertionError("Unexpected authentication");
        });
        assertThat(response.getStatus()).isEqualTo(404);
        assertThat(OrganizationContext.current()).isEmpty();
    }

    @Test
    void usesTheStoredHostAndReleasesItOnFailure() {
        var directory = mock(OrganizationDirectory.class);
        when(directory.active(SECOND.host())).thenReturn(Optional.of(SECOND));
        var request = new MockHttpServletRequest();
        request.setServerName("TWO.example.test");
        request.setServerPort(8000);
        var filter = new OrganizationFilter(directory);
        assertThatThrownBy(() -> filter.doFilter(request, new MockHttpServletResponse(), (req, res) -> {
                    var scope = OrganizationContext.current().orElseThrow();
                    assertThat(scope).isEqualTo(SECOND);
                    assertThat(scope.address(URI.create("https://one.example.test:8443/path")))
                            .isEqualTo(URI.create("https://two.example.test:8443/path"));
                    assertThatThrownBy(FIRST::bind).isInstanceOf(IllegalStateException.class);
                    throw new IOException("client closed");
                }))
                .isInstanceOf(IOException.class);
        assertThat(OrganizationContext.current()).isEmpty();
    }
}

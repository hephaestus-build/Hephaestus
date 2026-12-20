package de.tum.cit.aet.hephaestus.workspaces;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import de.tum.cit.aet.hephaestus.platform.security.SecurityHeaders;
import de.tum.cit.aet.hephaestus.testconfig.BaseUnitTest;
import de.tum.cit.aet.hephaestus.workspaces.addresses.PublicWorkspaceHostProperties;
import de.tum.cit.aet.hephaestus.workspaces.addresses.WorkspaceAddresses;
import java.net.URI;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

class PublicWorkspaceHostPropertiesTest extends BaseUnitTest {
    @ParameterizedTest
    @ValueSource(
            strings = {
                "",
                "https://hephaestus.build",
                "hephaestus.build:443",
                "Hephaestus.build",
                "hephaestus.build/",
                "build",
                "bad-.build",
                "127.0.0.1",
                "127.1",
                "0x7f.0x1",
                "example.123"
            })
    void shouldRejectBaseDomainWhenItCannotNameWorkspaceHosts(String domain) {
        assertThatThrownBy(() -> new PublicWorkspaceHostProperties(true, domain))
                .isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    void shouldAddressAWorkspaceAsAPathOfTheWebApp() {
        assertThat(WorkspaceAddresses.of("https://hephaestus.build/", "ls1intum"))
                .isEqualTo("https://hephaestus.build/w/ls1intum");
    }

    @ParameterizedTest
    @ValueSource(strings = {"http://localhost:4200", "https://app.hephaestus.build", "https://hephaestus.build/"})
    void shouldRefuseToStartWhenTheWebAppIsNotOnTheBaseDomain(String webappUrl) {
        var headers = new SecurityHeaders(URI.create("https://hephaestus.build"));
        assertThatThrownBy(() -> new WorkspaceHostGuardConfiguration.Filter(
                        "hephaestus.build", webappUrl, URI.create("https://hephaestus.build"), headers))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("webapp URL");
    }

    @ParameterizedTest
    @ValueSource(
            strings = {
                "https://api.hephaestus.build",
                "http://hephaestus.build",
                "https://hephaestus.build:8443",
                "https://example.com"
            })
    void shouldRefuseToStartWhenTheIssuerIsNotOnTheBaseDomain(String issuer) {
        var headers = new SecurityHeaders(URI.create("https://hephaestus.build"));
        assertThatThrownBy(() -> new WorkspaceHostGuardConfiguration.Filter(
                        "hephaestus.build", "https://hephaestus.build", URI.create(issuer), headers))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("auth issuer");
    }
}

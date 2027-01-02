package de.tum.cit.aet.hephaestus.platform.security;

import static org.assertj.core.api.Assertions.assertThat;

import de.tum.cit.aet.hephaestus.testconfig.BaseUnitTest;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;

class ServerAddressTest extends BaseUnitTest {

    @ParameterizedTest
    @CsvSource({
        "OIDC, https://kc.example.org/realms/school, https://kc.example.org:443/realms/school, false",
        "OIDC, https://kc.example.org/realms/school, https://KC.example.org/realms/school, false",
        "OIDC, https://kc.example.org/realms/school, https://kc.example.org/realms/other, false",
        "OIDC, https://kc.example.org/realms/school, https://kc.example.org, false",
        "OIDC, https://kc.example.org, https://kc.example.org/, false",
        "GITLAB, https://gitlab.example.org/a, https://GitLab.example.org:443/b/, false",
        "GITLAB, https://gitlab.example.org/a, https://GitLab.example.org:443/a/, true",
        "GITLAB, https://gitlab.example.org/a, https://GitLab.example.org:443/, false",
        "GITLAB, https://gitlab.example.org, https://GitLab.example.org/, true",
        "OUTLINE, https://wiki.example.org, https://wiki.example.org:443, true",
        "GITLAB, https://gitlab.example.org, https://gitlab.example.com, false",
    })
    void shouldCompareStoredProviderNamespaces(String type, String serverUrl, String otherServerUrl, boolean same) {
        var address = ServerAddress.lookup(type, serverUrl);
        assertThat(address).isPresent();
        assertThat(address.equals(ServerAddress.lookup(type, otherServerUrl))).isEqualTo(same);
    }

    @ParameterizedTest
    @CsvSource({"OIDC, not a url", "GITLAB, not a url"})
    void shouldMatchNothingWhenTheUrlHasNoOrigin(String type, String serverUrl) {
        assertThat(ServerAddress.lookup(type, serverUrl)).isEmpty();
    }

    @ParameterizedTest
    @CsvSource({
        "HTTPS://HOST:443/Case/A%2Fb///, https://host/Case/A%2Fb",
        "HTTP://HOST:80/, http://host",
        "https://HOST:8443/path, https://host:8443/path",
        "https://[::1]:443/, https://[0:0:0:0:0:0:0:1]"
    })
    void shouldPreserveTheRawPathAndNonDefaultPort(String raw, String expected) {
        var address = new ServerAddress(raw);
        assertThat(address.value()).isEqualTo(expected);
        assertThat(new ServerAddress(address.value())).isEqualTo(address);
    }

    @Test
    void shouldAcceptARepositoryBelowTheInstallationWithoutLimitingTheCloneUrlToTheServerColumn() {
        var server = new ServerAddress("https://gitlab.example.com/gitlab/");
        String clone = "HTTPS://GITLAB.EXAMPLE.COM:443/gitlab/" + "group/".repeat(90) + "a%20project.git";

        assertThat(server.contains(clone)).isTrue();
        assertThat(ServerAddress.same(server.value(), "https://gitlab.example.com/gitlab/g/p.git"))
                .isFalse();
    }

    @ParameterizedTest
    @ValueSource(
            strings = {
                "https://other.example.com/gitlab/g/p.git",
                "https://gitlab.example.com.evil.test/gitlab/g/p.git",
                "http://gitlab.example.com/gitlab/g/p.git",
                "https://gitlab.example.com:8443/gitlab/g/p.git",
                "https://gitlab.example.com/other/g/p.git",
                "https://gitlab.example.com/gitlab-other/g/p.git",
                "https://gitlab.example.com/GitLab/g/p.git",
                "https://gitlab.example.com/gitlab/",
                "https://gitlab.example.com/gitlab/g/./p.git",
                "https://gitlab.example.com/gitlab/../g/p.git",
                "https://gitlab.example.com/gitlab/%2e%2E/g/p.git",
                "https://gitlab.example.com/gitlab/g%2Fp.git",
                "https://gitlab.example.com/gitlab/g%252fp.git",
                "https://gitlab.example.com/gitlab/%252e%252e/g/p.git",
                "https://gitlab.example.com/gitlab/g%5cp.git",
                "https://alice@gitlab.example.com/gitlab/g/p.git",
                "https://gitlab.example.com/gitlab/g/p.git?ref=main",
                "https://gitlab.example.com/gitlab/g/p.git#main",
                "not a URL"
            })
    void shouldRefuseAmbiguousPathsAndOtherInstallations(String url) {
        assertThat(new ServerAddress("https://gitlab.example.com/gitlab").contains(url))
                .isFalse();
    }
}

package de.tum.cit.aet.hephaestus.platform.security;

import static org.assertj.core.api.Assertions.assertThat;

import de.tum.cit.aet.hephaestus.accounts.sessions.auth.AuthPropertiesFixture;
import de.tum.cit.aet.hephaestus.testconfig.BaseUnitTest;
import java.net.URI;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.NullAndEmptySource;
import org.junit.jupiter.params.provider.ValueSource;

class PublicApiUrlsTest extends BaseUnitTest {
    private static final PublicApiUrls EXAMPLE =
            new PublicApiUrls(AuthPropertiesFixture.withIssuer(URI.create("https://example.org/api")));

    @ParameterizedTest
    @CsvSource(
            value = {
                "https://example.org | https://example.org/api",
                "https://example.org/api | https://example.org/api",
                "https://example.org/old | https://example.org/api",
                "http://localhost:8080 | http://localhost:8080/api"
            },
            delimiter = '|')
    void shouldUseTheConfiguredOriginAndTheApiPath(String issuer, String expectedBase) {
        var urls = new PublicApiUrls(AuthPropertiesFixture.withIssuer(URI.create(issuer)));
        assertThat(urls.uri("/items/{id}", "opaque/token").toString())
                .isEqualTo(expectedBase + "/items/opaque%2Ftoken");
    }

    @ParameterizedTest
    @CsvSource(
            value = {
                "https://example.org/api | https://example.org",
                "https://example.org/old | https://example.org",
                "http://localhost:8080 | http://localhost:8080"
            },
            delimiter = '|')
    void shouldKeepReceiverPathsOutsideTheApiPrefix(String issuer, String origin) {
        var urls = new PublicApiUrls(AuthPropertiesFixture.withIssuer(URI.create(issuer)));
        assertThat(urls.originUri("/webhooks/provider/{route}", "opaque/token").toString())
                .isEqualTo(origin + "/webhooks/provider/opaque%2Ftoken");
    }

    @ParameterizedTest
    @ValueSource(
            strings = {
                "https://example.org",
                "https://example.org/webhooks/provider/route",
                "https://example.org:443/old/path?query=1",
                "HTTPS://EXAMPLE.ORG/webhooks"
            })
    void shouldKnowAUrlOfItsOwnOrigin(String url) {
        assertThat(EXAMPLE.hasOwnOrigin(url)).isTrue();
    }

    @ParameterizedTest
    @CsvSource({
        "https://old.example.org:8443/webhooks/provider/route, https://example.org/webhooks/provider/route",
        "https://old.example.org/webhooks?key=1, https://example.org/webhooks?key=1",
        "https://old.example.org, https://example.org"
    })
    void shouldKeepThePathOfAUrlAtItsOwnOrigin(String url, String expected) {
        assertThat(EXAMPLE.atOwnOrigin(url)).isEqualTo(expected);
    }

    @ParameterizedTest
    @NullAndEmptySource
    @ValueSource(
            strings = {
                "https://copy.example.org/webhooks",
                "https://example.org.evil.example/webhooks",
                "https://example.org@evil.example/webhooks",
                "http://example.org/webhooks",
                "https://example.org:8443/webhooks",
                "/webhooks/provider/route",
                "https://example.org/a b",
                "not a url"
            })
    void shouldNotTakeAnotherOrAnUnreadableUrlForItsOwn(@Nullable String url) {
        assertThat(EXAMPLE.hasOwnOrigin(url)).isFalse();
    }
}

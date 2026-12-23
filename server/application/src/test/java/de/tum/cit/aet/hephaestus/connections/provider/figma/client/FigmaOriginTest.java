package de.tum.cit.aet.hephaestus.connections.provider.figma.client;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.boot.context.properties.bind.Binder;
import org.springframework.mock.env.MockEnvironment;

@Tag("unit")
class FigmaOriginTest {

    private static final String PROPERTY = "hephaestus.integration.figma.api-base-url";

    private static FigmaProperties properties(MockEnvironment environment) {
        return Binder.get(environment).bindOrCreate("hephaestus.integration.figma", FigmaProperties.class);
    }

    @Test
    void shouldDefaultToFigmaAndAcceptAnotherHttpsOrigin() {
        var environment = new MockEnvironment();
        assertThat(properties(environment).origin(environment)).isEqualTo("https://api.figma.com");
        environment.setProperty(PROPERTY, "https://fake.example:8443");
        assertThat(properties(environment).origin(environment)).isEqualTo("https://fake.example:8443");
    }

    @ParameterizedTest
    @ValueSource(strings = {"http://localhost:9000", "http://127.0.0.1"})
    void shouldAcceptLoopbackHttpOnlyInDevelopment(String url) {
        var environment = new MockEnvironment().withProperty(PROPERTY, url);
        assertThatThrownBy(() -> properties(environment).origin(environment))
                .isInstanceOf(IllegalArgumentException.class);
        environment.setActiveProfiles("dev");
        assertThat(properties(environment).origin(environment)).isEqualTo(url);
        environment.setActiveProfiles("dev", "prod");
        assertThatThrownBy(() -> properties(environment).origin(environment))
                .isInstanceOf(IllegalArgumentException.class);
    }

    @ParameterizedTest
    @ValueSource(
            strings = {
                "http://fake.example",
                "http://localhost.example",
                "http://127.0.0.2",
                "ftp://localhost",
                "https://user:secret@fake.example",
                "https://fake.example/path",
                "https://fake.example/",
                "https://fake.example?query",
                "https://fake.example#fragment",
                "https://fake.example:65536",
                "https:///missing",
                "no origin",
                ""
            })
    void shouldRejectInvalidOriginsWithoutEchoingTheValueEvenInDevelopment(String url) {
        var environment = new MockEnvironment().withProperty(PROPERTY, url);
        environment.setActiveProfiles("dev");
        assertThatThrownBy(() -> properties(environment).origin(environment))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining(PROPERTY)
                .hasMessageNotContaining("secret")
                .hasNoCause();
    }
}

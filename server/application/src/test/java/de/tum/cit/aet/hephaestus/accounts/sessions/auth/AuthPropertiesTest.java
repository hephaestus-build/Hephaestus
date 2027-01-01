package de.tum.cit.aet.hephaestus.accounts.sessions.auth;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import de.tum.cit.aet.hephaestus.accounts.identities.provider.LoginProvider.ProviderType;
import de.tum.cit.aet.hephaestus.accounts.sessions.auth.AuthProperties.LoginProviderSeed;
import de.tum.cit.aet.hephaestus.testconfig.BaseUnitTest;
import java.io.IOException;
import java.time.Duration;
import java.util.Map;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.EnumSource;
import org.springframework.boot.context.properties.bind.Bindable;
import org.springframework.boot.context.properties.bind.Binder;
import org.springframework.boot.context.properties.bind.PropertySourcesPlaceholdersResolver;
import org.springframework.boot.context.properties.source.ConfigurationPropertySources;
import org.springframework.boot.context.properties.source.MapConfigurationPropertySource;
import org.springframework.boot.env.YamlPropertySourceLoader;
import org.springframework.core.env.MutablePropertySources;
import org.springframework.core.env.StandardEnvironment;
import org.springframework.core.env.SystemEnvironmentPropertySource;
import org.springframework.core.io.ClassPathResource;

class AuthPropertiesTest extends BaseUnitTest {

    @ParameterizedTest
    @CsvSource({"'',false", "placeholder,false", "other,true"})
    void shouldDetectLoginCredentialsWhenTheSecretIsNotTheEvaluationPlaceholder(String secret, boolean expected) {
        var source = new MapConfigurationPropertySource(Map.of(
                "hephaestus.auth.login-providers.test.type",
                "OIDC",
                "hephaestus.auth.login-providers.test.client-secret",
                secret));
        var properties = new Binder(source).bindOrCreate("hephaestus.auth", Bindable.of(AuthProperties.class));

        assertThat(properties.hasLoginSecretOtherThan("placeholder")).isEqualTo(expected);
    }

    @Test
    void shouldRejectInsecureCookiesWhenTheIssuerUsesHttps() {
        var source = new MapConfigurationPropertySource(Map.of(
                "hephaestus.auth.issuer", "https://example.com",
                "hephaestus.auth.cookie-secure", "false",
                "hephaestus.auth.cookie-name", "HEPHAESTUS_AT"));
        assertThatThrownBy(() -> new Binder(source).bindOrCreate("hephaestus.auth", Bindable.of(AuthProperties.class)))
                .hasRootCauseInstanceOf(IllegalArgumentException.class)
                .hasStackTraceContaining("cookie-secure must be true");
    }

    @Test
    void shouldRejectTheHostPrefixWhenCookiesAreInsecure() {
        var source = new MapConfigurationPropertySource(Map.of("hephaestus.auth.cookie-secure", "false"));
        assertThatThrownBy(() -> new Binder(source).bindOrCreate("hephaestus.auth", Bindable.of(AuthProperties.class)))
                .hasRootCauseInstanceOf(IllegalArgumentException.class)
                .hasStackTraceContaining("cookie-name must not use __Host-");
    }

    @Test
    void shouldAllowUnprefixedInsecureCookiesWhenTheIssuerUsesHttp() {
        var source = new MapConfigurationPropertySource(
                Map.of("hephaestus.auth.cookie-secure", "false", "hephaestus.auth.cookie-name", "HEPHAESTUS_AT"));
        assertThat(new Binder(source)
                        .bindOrCreate("hephaestus.auth", Bindable.of(AuthProperties.class))
                        .cookieSecure())
                .isFalse();
    }

    @Test
    void shouldBindBoundedLowRiskSessionDefaultsWhenNoOverridesAreConfigured() {
        AuthProperties properties = new Binder(new MapConfigurationPropertySource())
                .bindOrCreate("hephaestus.auth", Bindable.of(AuthProperties.class));
        assertThat(properties.accessTtl()).isEqualTo(Duration.ofHours(24));
        assertThat(properties.sessionMaxLifetime()).isEqualTo(Duration.ofDays(7));
        assertThat(properties.stepUpMaxAge()).isEqualTo(Duration.ofMinutes(5));
        assertThat(properties.cookieSecure()).isTrue();
    }

    @Test
    void shouldKeepApplicationConfigurationAlignedWithSessionDefaults() throws IOException {
        var sources = new MutablePropertySources();
        new YamlPropertySourceLoader()
                .load("application", new ClassPathResource("application.yml"))
                .forEach(sources::addLast);
        var binder = new Binder(
                ConfigurationPropertySources.from(sources), new PropertySourcesPlaceholdersResolver(sources));
        AuthProperties configured = binder.bindOrCreate("hephaestus.auth", Bindable.of(AuthProperties.class));
        AuthProperties defaults = new Binder(new MapConfigurationPropertySource())
                .bindOrCreate("hephaestus.auth", Bindable.of(AuthProperties.class));
        assertThat(configured.accessTtl()).isEqualTo(defaults.accessTtl());
        assertThat(configured.sessionMaxLifetime()).isEqualTo(defaults.sessionMaxLifetime());
    }

    @Test
    void shouldApplyDocumentedSessionEnvironmentOverrides() throws IOException {
        var sources = new MutablePropertySources();
        sources.addFirst(new SystemEnvironmentPropertySource(
                "environment",
                Map.of(
                        "HEPHAESTUS_AUTH_ACCESS_TTL", "2h",
                        "HEPHAESTUS_AUTH_SESSION_MAX_LIFETIME", "3d",
                        "HEPHAESTUS_AUTH_STEP_UP_MAX_AGE", "2m")));
        new YamlPropertySourceLoader()
                .load("application", new ClassPathResource("application.yml"))
                .forEach(sources::addLast);
        var binder = new Binder(
                ConfigurationPropertySources.from(sources), new PropertySourcesPlaceholdersResolver(sources));
        AuthProperties configured = binder.bindOrCreate("hephaestus.auth", Bindable.of(AuthProperties.class));
        assertThat(configured.accessTtl()).isEqualTo(Duration.ofHours(2));
        assertThat(configured.sessionMaxLifetime()).isEqualTo(Duration.ofDays(3));
        assertThat(configured.stepUpMaxAge()).isEqualTo(Duration.ofMinutes(2));
    }

    @Test
    void shouldBindAnOidcLoginProviderSeedFromTheVariablesThatTheChartRenders() throws IOException {
        var sources = new MutablePropertySources();
        // Spring maps variable names to properties only for the source with the process environment's name.
        sources.addFirst(new SystemEnvironmentPropertySource(
                StandardEnvironment.SYSTEM_ENVIRONMENT_PROPERTY_SOURCE_NAME,
                Map.of(
                        "HEPHAESTUS_AUTH_LOGINPROVIDERS_STAGING_TYPE", "OIDC",
                        "HEPHAESTUS_AUTH_LOGINPROVIDERS_STAGING_BASEURL", "https://staging.example.org/test-idp",
                        "HEPHAESTUS_AUTH_LOGINPROVIDERS_STAGING_CLIENTID", "hephaestus-staging",
                        "HEPHAESTUS_AUTH_LOGINPROVIDERS_STAGING_CLIENTSECRET", "s3cret",
                        "HEPHAESTUS_AUTH_LOGINPROVIDERS_STAGING_DISPLAYNAME", "Staging test sign-in")));
        new YamlPropertySourceLoader()
                .load("application", new ClassPathResource("application.yml"))
                .forEach(sources::addLast);
        var binder = new Binder(
                ConfigurationPropertySources.from(sources), new PropertySourcesPlaceholdersResolver(sources));

        AuthProperties configured = binder.bindOrCreate("hephaestus.auth", Bindable.of(AuthProperties.class));

        assertThat(configured.loginProviders())
                .hasEntrySatisfying(
                        "figma",
                        figma -> assertThat(figma.allowAccountCreation()).isFalse());
        assertThat(configured.loginProviders().get("staging"))
                .isEqualTo(new AuthProperties.LoginProviderSeed(
                        ProviderType.OIDC,
                        "https://staging.example.org/test-idp",
                        "hephaestus-staging",
                        "s3cret",
                        "Staging test sign-in",
                        false));
    }

    @ParameterizedTest
    @CsvSource({"8080, http://localhost:8080/api", "8097, http://localhost:8097/api"})
    void shouldPinLocalCallbackToConfiguredServerPortWhenIssuerIsUnset(String port, String expected)
            throws IOException {
        var sources = new MutablePropertySources();
        sources.addFirst(new SystemEnvironmentPropertySource(
                "test-env",
                Map.of(
                        "SERVER_PORT",
                        port,
                        "HEPHAESTUS_AUTH_COOKIE_SECURE",
                        "false",
                        "HEPHAESTUS_AUTH_COOKIE_NAME",
                        "HEPHAESTUS_AT")));
        new YamlPropertySourceLoader()
                .load("application", new ClassPathResource("application.yml"))
                .forEach(sources::addLast);
        var binder = new Binder(
                ConfigurationPropertySources.from(sources), new PropertySourcesPlaceholdersResolver(sources));
        var configured = binder.bindOrCreate("hephaestus.auth", Bindable.of(AuthProperties.class));
        assertThat(configured.apiBaseUrl()).isEqualTo(expected);
    }

    @Nested
    class SeedConfiguredGate {

        private static LoginProviderSeed seed(ProviderType type, String clientId, String clientSecret) {
            return new LoginProviderSeed(type, "https://example.test", clientId, clientSecret, "", false);
        }

        @ParameterizedTest
        @EnumSource(ProviderType.class)
        @DisplayName("both credential halves present → configured")
        void bothHalves_isConfigured(ProviderType type) {
            LoginProviderSeed both = seed(type, "client-id", "client-secret");

            assertThat(both.configured()).isTrue();
            assertThat(both.partiallyConfigured()).isFalse();
            assertThat(both.missingCredentialField()).isEmpty();
        }

        @ParameterizedTest
        @EnumSource(ProviderType.class)
        @DisplayName("client id without a secret is NOT configured — it would seed a provider that cannot exchange")
        void clientIdWithoutSecret_isNotConfigured(ProviderType type) {
            LoginProviderSeed halfFilled = seed(type, "client-id", "  ");

            assertThat(halfFilled.configured()).isFalse();
            assertThat(halfFilled.partiallyConfigured()).isTrue();
            assertThat(halfFilled.missingCredentialField()).isEqualTo("client-secret");
        }

        @ParameterizedTest
        @EnumSource(ProviderType.class)
        @DisplayName("a secret without a client id is NOT configured either")
        void secretWithoutClientId_isNotConfigured(ProviderType type) {
            LoginProviderSeed halfFilled = seed(type, "", "client-secret");

            assertThat(halfFilled.configured()).isFalse();
            assertThat(halfFilled.partiallyConfigured()).isTrue();
            assertThat(halfFilled.missingCredentialField()).isEqualTo("client-id");
        }

        @Test
        @DisplayName("an entirely blank slot is silence, not a misconfiguration — credential-less pods still boot")
        void blankSlot_isNeitherConfiguredNorPartial() {
            LoginProviderSeed blank = seed(ProviderType.OUTLINE, "", "");

            assertThat(blank.configured()).isFalse();
            assertThat(blank.partiallyConfigured()).isFalse();
        }
    }
}

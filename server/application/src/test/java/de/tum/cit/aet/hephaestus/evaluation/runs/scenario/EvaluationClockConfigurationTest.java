package de.tum.cit.aet.hephaestus.evaluation.runs.scenario;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import de.tum.cit.aet.hephaestus.accounts.signin.auth.AuthProperties;
import de.tum.cit.aet.hephaestus.accounts.signin.spi.LoginProviderQuery;
import de.tum.cit.aet.hephaestus.platform.runtime.time.ControlledClock;
import de.tum.cit.aet.hephaestus.platform.runtime.time.TimeConfig;
import de.tum.cit.aet.hephaestus.platform.tenancy.OrganizationContext;
import de.tum.cit.aet.hephaestus.platform.tenancy.OrganizationJobs;
import de.tum.cit.aet.hephaestus.platform.testmode.EvaluationProperties;
import de.tum.cit.aet.hephaestus.testconfig.GaugeFixtures;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.Optional;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.boot.context.properties.ConfigurationPropertiesScan;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;
import org.springframework.boot.test.context.runner.WebApplicationContextRunner;
import org.springframework.context.annotation.Configuration;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.web.servlet.config.annotation.EnableWebMvc;

@Tag("unit")
class EvaluationClockConfigurationTest {

    private static final String ENABLED = "hephaestus.evaluation.controlled-clock.enabled=true";

    @Test
    void shouldKeepTheSystemClockWhenTheServerRoleIsDisabled() {
        new ApplicationContextRunner()
                .withUserConfiguration(TimeConfig.class, EvaluationConfiguration.class)
                .withPropertyValues(ENABLED, "hephaestus.runtime.server.enabled=false")
                .run(context -> {
                    assertThat(context).hasSingleBean(Clock.class).doesNotHaveBean(ControlledClock.class);
                    assertThat(context.getBean(Clock.class)).isEqualTo(Clock.systemUTC());
                });
    }

    @Test
    void shouldLeaveBothRoutesUnregisteredOnTheProductionProfileEvenWithTheFlagOn() {
        new WebApplicationContextRunner()
                .withUserConfiguration(
                        WebConfig.class, TimeConfig.class, EvaluationController.class, EvaluationConfiguration.class)
                .withPropertyValues(ENABLED, "spring.profiles.active=prod")
                .run(context -> {
                    assertThat(context)
                            .hasSingleBean(Clock.class)
                            .doesNotHaveBean(EvaluationController.class)
                            .doesNotHaveBean(EvaluationProperties.class);
                    assertThat(context.getBean(Clock.class)).isEqualTo(Clock.systemUTC());
                    var mvc = MockMvcBuilders.webAppContextSetup(context).build();
                    mvc.perform(post("/internal/evaluation/clock")).andExpect(status().isNotFound());
                    mvc.perform(post("/internal/evaluation/settle")).andExpect(status().isNotFound());
                });
    }

    @Configuration(proxyBeanMethods = false)
    @EnableWebMvc
    @ConfigurationPropertiesScan(basePackageClasses = EvaluationProperties.class)
    static class WebConfig {}

    @ParameterizedTest
    @ValueSource(strings = {"hephaestus.integration.github.app.client-secret", "spring.mail.password"})
    void shouldRefuseToStartWhenAProviderCredentialIsConfigured(String key) {
        new ApplicationContextRunner()
                .withUserConfiguration(TimeConfig.class, EvaluationConfiguration.class)
                .withBean(AuthProperties.class, () -> mock(AuthProperties.class))
                .withPropertyValues(ENABLED, key + "=fixture_for_refusal")
                .run(context -> assertThat(context)
                        .hasFailed()
                        .getFailure()
                        .hasRootCauseMessage("Controlled clock cannot run with a provider credential: " + key));
    }

    @Test
    void shouldRefuseToStartWhenALoginProviderIsStored() {
        var loginProviders = mock(LoginProviderQuery.class);
        var second = new OrganizationContext(2, "second.example", false);
        when(loginProviders.hasStoredProvider())
                .thenAnswer(call -> OrganizationContext.current().equals(Optional.of(second)));
        new ApplicationContextRunner()
                .withUserConfiguration(TimeConfig.class, EvaluationConfiguration.class)
                .withBean(AuthProperties.class, () -> mock(AuthProperties.class))
                .withBean(LoginProviderQuery.class, () -> loginProviders)
                .withBean(
                        OrganizationJobs.class,
                        () -> GaugeFixtures.organizations(new OrganizationContext(1, "first.example", true), second))
                .withPropertyValues(ENABLED)
                .run(context -> assertThat(context)
                        .hasFailed()
                        .getFailure()
                        .hasMessage("Controlled clock cannot run with stored login credentials"));
    }

    @Test
    void shouldShareTheControlledInstantAcrossTimeZones() {
        var clock = new ControlledClock(Instant.EPOCH);
        var zone = ZoneOffset.ofHours(2);
        Clock sameTime = clock.withZone(zone);

        clock.set(Instant.EPOCH.plusSeconds(1));

        assertThat(sameTime.getZone()).isEqualTo(zone);
        assertThat(sameTime.instant()).isEqualTo(clock.instant());
    }
}

package de.tum.cit.aet.hephaestus.operations.practices.research;

import static org.assertj.core.api.Assertions.assertThat;

import de.tum.cit.aet.hephaestus.testconfig.BaseUnitTest;
import org.junit.jupiter.api.Test;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;
import org.springframework.boot.validation.autoconfigure.ValidationAutoConfiguration;
import org.springframework.context.annotation.Configuration;

class ResearchPropertiesTest extends BaseUnitTest {

    private final ApplicationContextRunner context = new ApplicationContextRunner()
            .withUserConfiguration(TestConfiguration.class, ValidationAutoConfiguration.class);

    @Test
    void shouldDefaultToTwentyParticipants() {
        context.run(result ->
                assertThat(result.getBean(ResearchProperties.class).minPeople()).isEqualTo(20));
    }

    @Test
    void shouldAcceptAHigherMinimum() {
        context.withPropertyValues("hephaestus.research.min-people=25")
                .run(result -> assertThat(
                                result.getBean(ResearchProperties.class).minPeople())
                        .isEqualTo(25));
    }

    @Test
    void shouldRefuseToStartBelowTwentyParticipants() {
        context.withPropertyValues("hephaestus.research.min-people=19")
                .run(result -> assertThat(result.getStartupFailure())
                        .rootCause()
                        .message()
                        .contains("minPeople"));
    }

    @Configuration(proxyBeanMethods = false)
    @EnableConfigurationProperties(ResearchProperties.class)
    static class TestConfiguration {}
}

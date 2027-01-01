package de.tum.cit.aet.hephaestus.operations.installation.feature;

import static org.assertj.core.api.Assertions.assertThat;

import de.tum.cit.aet.hephaestus.testconfig.BaseUnitTest;
import java.io.IOException;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;
import org.springframework.boot.env.YamlPropertySourceLoader;
import org.springframework.core.env.PropertySource;
import org.springframework.core.env.StandardEnvironment;
import org.springframework.core.env.SystemEnvironmentPropertySource;
import org.springframework.core.io.ClassPathResource;

/**
 * Two env-var names reach each CONFIG feature flag: the long {@code HEPHAESTUS_FEATURES_FLAGS_*} form that
 * the environment resolves to the property, and the short name that {@code application.yml} reads
 * through a placeholder. These tests read the shipped {@code application.yml} through a real
 * {@link SystemEnvironmentPropertySource}, so neither route can quietly stop working.
 */
class FeatureFlagEnvBindingTest extends BaseUnitTest {

    @Test
    void pageExperienceMetricsIsSettableByItsDocumentedEnvVar() throws Exception {
        assertThat(isOn("page-experience-metrics", Map.of("PAGE_EXPERIENCE_METRICS", "true")))
                .isTrue();
    }

    @Test
    void pageExperienceMetricsIsOffWhenNothingIsSet() throws Exception {
        assertThat(isOn("page-experience-metrics", Map.of())).isFalse();
    }

    @Test
    void pageToolsIsSettableByItsDocumentedEnvVar() throws Exception {
        assertThat(isOn("page-tools", Map.of("PAGE_TOOLS", "true"))).isTrue();
    }

    @Test
    void pageToolsIsOffWhenNothingIsSet() throws Exception {
        assertThat(isOn("page-tools", Map.of())).isFalse();
    }

    /** An env var outranks the config file that holds the short name's placeholder. */
    @Test
    void theLongSpellingWinsOverTheShortNamesPlaceholder() throws Exception {
        assertThat(isOn(
                        "page-experience-metrics",
                        Map.of(
                                "HEPHAESTUS_FEATURES_FLAGS_PAGE_EXPERIENCE_METRICS",
                                "true",
                                "PAGE_EXPERIENCE_METRICS",
                                "false")))
                .isTrue();
    }

    private static boolean isOn(String flag, Map<String, Object> envVars) throws IOException {
        StandardEnvironment environment = new StandardEnvironment();
        environment
                .getPropertySources()
                .replace(
                        StandardEnvironment.SYSTEM_ENVIRONMENT_PROPERTY_SOURCE_NAME,
                        new SystemEnvironmentPropertySource(
                                StandardEnvironment.SYSTEM_ENVIRONMENT_PROPERTY_SOURCE_NAME, envVars));
        List<PropertySource<?>> yaml =
                new YamlPropertySourceLoader().load("application.yml", new ClassPathResource("application.yml"));
        yaml.forEach(source -> environment.getPropertySources().addLast(source));

        return environment.getRequiredProperty("hephaestus.features.flags." + flag, Boolean.class);
    }
}

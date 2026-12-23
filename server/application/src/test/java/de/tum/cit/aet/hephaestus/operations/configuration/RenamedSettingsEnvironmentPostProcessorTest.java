package de.tum.cit.aet.hephaestus.operations.configuration;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import de.tum.cit.aet.hephaestus.testconfig.BaseUnitTest;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.charset.StandardCharsets;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.regex.Pattern;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.boot.EnvironmentPostProcessor;
import org.springframework.boot.SpringApplication;
import org.springframework.boot.context.properties.source.ConfigurationPropertySources;
import org.springframework.boot.env.YamlPropertySourceLoader;
import org.springframework.core.env.ConfigurableEnvironment;
import org.springframework.core.env.PropertySource;
import org.springframework.core.env.StandardEnvironment;
import org.springframework.core.env.SystemEnvironmentPropertySource;
import org.springframework.core.io.ClassPathResource;
import org.springframework.core.io.support.SpringFactoriesLoader;

/** What the server does with a setting that still has its old name. */
class RenamedSettingsEnvironmentPostProcessorTest extends BaseUnitTest {

    private static final String SECRET = "a-webhook-secret-that-no-message-shows";
    private static final String OTHER = "another-webhook-secret-that-no-message-shows";

    @Test
    @DisplayName("a release Secret from before the rename: the refusal names the new key and the command")
    void shouldRefuseToStartWhenOnlyTheOldNameHasTheValue() {
        assertThatThrownBy(() -> check(Map.of("WEBHOOK_SECRET", SECRET)))
                .hasMessageContaining("WEBHOOK_SECRET is now GITHUB_WEBHOOK_SECRET, which has no value")
                .hasMessageContaining("sh hephaestus-keys.sh --rename-keys")
                .hasMessageNotContaining(SECRET);
    }

    @Test
    void shouldRefuseToStartWhenTheTwoNamesHaveDifferentValues() {
        assertThatThrownBy(() -> check(Map.of("WEBHOOK_SECRET", SECRET, "GITHUB_WEBHOOK_SECRET", OTHER)))
                .hasMessageContaining("WEBHOOK_SECRET is now GITHUB_WEBHOOK_SECRET. The two have different values")
                .hasMessageNotContaining(SECRET)
                .hasMessageNotContaining(OTHER);
    }

    @Test
    @DisplayName("the old keys that stay for a rollback do not stop the server")
    void shouldStartWhenBothNamesHaveTheSameValue() {
        assertThatCode(() -> check(Map.of("WEBHOOK_SECRET", SECRET, "GITHUB_WEBHOOK_SECRET", SECRET)))
                .doesNotThrowAnyException();
    }

    @Test
    void shouldStartWhenOnlyNewNamesAreSet() {
        assertThatCode(() -> check(Map.of("GITHUB_WEBHOOK_SECRET", SECRET, "SLACK_CLIENT_ID", "1.2")))
                .doesNotThrowAnyException();
    }

    @Test
    @DisplayName("a blank old Slack name would win over the new one")
    void shouldRefuseToStartWhenABlankOldNameHidesTheNewValue() {
        assertThatThrownBy(() -> check(Map.of("HEPHAESTUS_INTEGRATION_SLACK_CLIENT_ID", "", "SLACK_CLIENT_ID", "1.2")))
                .hasMessageContaining("HEPHAESTUS_INTEGRATION_SLACK_CLIENT_ID is now SLACK_CLIENT_ID");
    }

    @Test
    @DisplayName("Spring quotes a value with an unresolved placeholder in its own message, the refusal does not")
    void shouldShowNoValueWhenItsPlaceholderCannotBeResolved() {
        assertThatThrownBy(() -> check(Map.of("WEBHOOK_SECRET", SECRET + "${UNKNOWN}")))
                .hasMessageContaining("WEBHOOK_SECRET is now GITHUB_WEBHOOK_SECRET, which has no value")
                .hasMessageNotContaining(SECRET);
    }

    @Test
    void shouldRefuseToStartWhenAnOldPropertyIsSetThroughItsEnvironmentVariable() {
        assertThatThrownBy(() -> check(Map.of("HEPHAESTUS_WEBHOOK_TOKENROTATION_THRESHOLDDAYS", "3")))
                .hasMessageContaining("hephaestus.webhook.token-rotation.threshold-days is now"
                        + " hephaestus.integration.gitlab.access-token-rotation.threshold-days");
    }

    @Test
    void shouldRunAtEachStart() {
        // Spring Boot's own processors need arguments that this test does not have.
        var started = SpringFactoriesLoader.forDefaultResourceLocation(
                        getClass().getClassLoader())
                .load(EnvironmentPostProcessor.class, (type, name, failure) -> {});

        assertThat(started).hasAtLeastOneElementOfType(RenamedSettingsEnvironmentPostProcessor.class);
    }

    @Test
    @DisplayName("each new variable of the list is one that application.yml reads, and no old one is")
    void shouldNameOnlyVariablesThatTheServerReads() throws IOException {
        Set<String> read = variablesOfApplicationYml();
        Set<String> boundByNameOnly = Set.of("HEPHAESTUS_CONNECTIONS_INBOX_CONCURRENCY");
        Map<String, String> renamed = RenamedSettingsEnvironmentPostProcessor.renamed();

        assertThat(renamed).isNotEmpty();
        assertThat(renamed.values().stream().filter(name -> !name.contains(".")))
                .allMatch(name -> read.contains(name) || boundByNameOnly.contains(name));
        assertThat(renamed.keySet()).doesNotContainAnyElementsOf(read);
    }

    private static Set<String> variablesOfApplicationYml() throws IOException {
        Set<String> names = new HashSet<>();
        var placeholder = Pattern.compile("\\$\\{([A-Z][A-Z0-9_]*)");
        String text = new ClassPathResource("application.yml").getContentAsString(StandardCharsets.UTF_8);
        var match = placeholder.matcher(text);
        while (match.find()) names.add(match.group(1));
        return names;
    }

    /** Runs the check over these environment variables and the shipped application.yml, as a start does. */
    private static void check(Map<String, Object> variables) {
        ConfigurableEnvironment environment = new StandardEnvironment();
        var sources = environment.getPropertySources();
        sources.remove(StandardEnvironment.SYSTEM_PROPERTIES_PROPERTY_SOURCE_NAME);
        sources.replace(
                StandardEnvironment.SYSTEM_ENVIRONMENT_PROPERTY_SOURCE_NAME,
                new SystemEnvironmentPropertySource(
                        StandardEnvironment.SYSTEM_ENVIRONMENT_PROPERTY_SOURCE_NAME, variables));
        shipped().forEach(sources::addLast);
        ConfigurationPropertySources.attach(environment);
        new RenamedSettingsEnvironmentPostProcessor().postProcessEnvironment(environment, new SpringApplication());
    }

    private static List<PropertySource<?>> shipped() {
        try {
            return new YamlPropertySourceLoader().load("application", new ClassPathResource("application.yml"));
        } catch (IOException unreadable) {
            throw new UncheckedIOException(unreadable);
        }
    }
}

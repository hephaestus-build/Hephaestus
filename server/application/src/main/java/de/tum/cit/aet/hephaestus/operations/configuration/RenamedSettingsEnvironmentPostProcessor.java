package de.tum.cit.aet.hephaestus.operations.configuration;

import de.tum.cit.aet.hephaestus.platform.web.DocsSite;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.util.Map;
import java.util.Objects;
import java.util.Properties;
import java.util.TreeMap;
import java.util.stream.Collectors;
import org.jspecify.annotations.Nullable;
import org.springframework.boot.EnvironmentPostProcessor;
import org.springframework.boot.SpringApplication;
import org.springframework.core.Ordered;
import org.springframework.core.env.ConfigurableEnvironment;
import org.springframework.core.env.Environment;
import org.springframework.core.io.ClassPathResource;
import org.springframework.core.io.support.PropertiesLoaderUtils;
import org.springframework.util.PlaceholderResolutionException;

/**
 * Refuses to start when a setting has a value under its old name only, or another value under its old name. Without
 * this check a server would run without that value and tell nobody. An old name with the value of the new one is no
 * error: the release Secret keeps the old keys until the operator removes them, so that the previous release can run
 * again.
 *
 * <p>The message names settings and never shows a value.
 */
public final class RenamedSettingsEnvironmentPostProcessor implements EnvironmentPostProcessor, Ordered {

    /** Each old name with its new one. The chart and hephaestus-keys.sh repeat the names that are keys of the Secret. */
    static final String RENAMED = "META-INF/renamed-settings.properties";

    private static final String GUIDE = "admin/secret-custody#keys-with-an-old-name";

    @Override
    public void postProcessEnvironment(ConfigurableEnvironment environment, SpringApplication application) {
        String refused = renamed().entrySet().stream()
                .map(name -> refusal(environment, name.getKey(), name.getValue()))
                .filter(Objects::nonNull)
                .collect(Collectors.joining("\n"));
        if (refused.isEmpty()) return;
        throw new IllegalStateException("The server does not start, because these settings have a new name:\n" + refused
                + "\nIf they are keys of the release Secret, run `sh hephaestus-keys.sh --rename-keys`: it copies each value to its"
                + " new name and shows no value. Rename every other setting where you set it."
                + " See " + DocsSite.page(environment.getProperty("spring.application.version", ""), GUIDE));
    }

    private static @Nullable String refusal(Environment environment, String old, String current) {
        String before = value(environment, old);
        if (before == null) return null;
        String now = Objects.requireNonNullElse(value(environment, current), "");
        if (before.equals(now)) return null;
        return " - " + old + " is now " + current
                + (now.isEmpty()
                        ? ", which has no value."
                        : ". The two have different values: keep the right value under the new name, and remove the old"
                                + " name.");
    }

    /**
     * The value, empty when it is blank, or null when nothing sets it. A blank old name counts, because Spring reads
     * {@code HEPHAESTUS_INTEGRATION_SLACK_CLIENT_ID} before the value that application.yml takes from the new name.
     */
    private static @Nullable String value(Environment environment, String name) {
        try {
            String value = environment.getProperty(name);
            return value != null && value.isBlank() ? "" : value;
        } catch (PlaceholderResolutionException unresolved) {
            // Its message quotes the value, which can be a secret.
            return "unresolved placeholder";
        }
    }

    static Map<String, String> renamed() {
        try {
            Properties names = PropertiesLoaderUtils.loadProperties(new ClassPathResource(RENAMED));
            return names.stringPropertyNames().stream()
                    .collect(Collectors.toMap(name -> name, names::getProperty, (one, other) -> one, TreeMap::new));
        } catch (IOException unreadable) {
            throw new UncheckedIOException(unreadable);
        }
    }

    /** Before the check of the production configuration, which would only report the new name as missing. */
    @Override
    public int getOrder() {
        return Ordered.LOWEST_PRECEDENCE - 1;
    }
}

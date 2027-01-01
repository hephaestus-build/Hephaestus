package de.tum.cit.aet.hephaestus.architecture;

import static org.assertj.core.api.Assertions.assertThat;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.regex.Pattern;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

@Tag("architecture")
class OrganizationBindingArchTest {
    private static final Path MAIN = Path.of("src/main");
    private static final Path BINDER =
            MAIN.resolve("java/de/tum/cit/aet/hephaestus/platform/persistence/EndedSessionTransactionManager.java");
    private static final Pattern CHANGE = Pattern.compile(
            "(?i)\\b(?:set\\s+(?:(?:local|session)\\s+)?|reset\\s+|set_config\\s*\\(\\s*['\"]?)\"?row_security\\b");

    @Test
    void onlyTransactionStartupEnablesRowSecurity() throws IOException {
        var writers = new ArrayList<Path>();
        try (var files = Files.walk(MAIN)) {
            for (var file : files.filter(Files::isRegularFile).toList()) {
                var name = file.toString();
                if ((name.endsWith(".java") || name.endsWith(".sql"))
                        && CHANGE.matcher(Files.readString(file)).find()) {
                    writers.add(file);
                }
            }
        }
        assertThat(writers).containsExactly(BINDER);
    }
}

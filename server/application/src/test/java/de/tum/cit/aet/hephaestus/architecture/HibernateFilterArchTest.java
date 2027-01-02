package de.tum.cit.aet.hephaestus.architecture;

import static org.assertj.core.api.Assertions.assertThat;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import org.junit.jupiter.api.Test;

class HibernateFilterArchTest extends HephaestusArchitectureTest {
    private static final Path SOURCES = Path.of("src/main/java/de/tum/cit/aet/hephaestus");

    /** An enabled filter makes Hibernate plan each JPQL query of the session again on every call, whatever it reads. */
    @Test
    void shouldEnableNoHibernateFilter() throws IOException {
        try (var files = Files.walk(SOURCES)) {
            assertThat(files.filter(path -> path.toString().endsWith(".java")))
                    .allSatisfy(file -> assertThat(Files.readString(file))
                            .doesNotContain("autoEnabled = true")
                            .doesNotContain(".enableFilter("));
        }
    }
}

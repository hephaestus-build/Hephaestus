package de.tum.cit.aet.hephaestus.architecture;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatIllegalArgumentException;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.file.Files;
import java.nio.file.Path;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

/** Keeps every repository file that this tier reads an input of its cached Gradle task. */
@Tag("architecture")
class RepositoryFileTest {
    private static final Path TESTS = Path.of("src/test/java");

    @Test
    void shouldRefuseAFileThatTheTaskDoesNotDeclare() {
        assertThat(RepositoryFile.of("package.json", "docs/a.mdx,package.json")).isRegularFile();
        assertThat(RepositoryFile.of("server/application/src/main/java", "package.json"))
                .isDirectory();
        assertThatIllegalArgumentException()
                .isThrownBy(() -> RepositoryFile.of("docs/b.mdx", "docs/a.mdx,package.json"))
                .withMessageContaining("docs/b.mdx")
                .withMessageContaining("architectureFiles");
    }

    @Test
    void shouldReachFilesOutsideTheModuleOnlyThroughRepositoryFile() throws IOException {
        try (var files = Files.walk(TESTS)) {
            var direct = files.filter(file -> file.toString().endsWith(".java"))
                    .filter(file -> !file.getFileName().toString().startsWith("RepositoryFile"))
                    .filter(file -> {
                        String source = read(file);
                        return inTier(file, source) && source.contains("\"../");
                    })
                    .toList();
            assertThat(direct)
                    .as("Read these files with RepositoryFile.of(\"<path from the repository root>\")")
                    .isEmpty();
        }
    }

    private static boolean inTier(Path file, String source) {
        return file.toString().contains("/architecture/")
                || source.contains("@Tag(\"architecture\")")
                || source.contains("extends HephaestusArchitectureTest");
    }

    private static String read(Path file) {
        try {
            return Files.readString(file);
        } catch (IOException failure) {
            throw new UncheckedIOException(failure);
        }
    }
}

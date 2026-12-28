package de.tum.cit.aet.hephaestus.agentruns.runtime;

import static org.assertj.core.api.Assertions.assertThat;

import de.tum.cit.aet.hephaestus.testconfig.BaseUnitTest;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.regex.Pattern;
import java.util.stream.Stream;
import org.junit.jupiter.api.Test;

class AgentVocabularySyncTest extends BaseUnitTest {

    @Test
    void shouldKeepRetiredPracticeWordsOutOfGenerationInstructions() throws IOException {
        // docs/contributor/practice-feedback-language.mdx retires this word for practices and what recurs.
        Pattern retired = Pattern.compile("\\bhabits?\\b", Pattern.CASE_INSENSITIVE);
        List<Path> instructions;
        try (Stream<Path> agent = Files.walk(resolveResource("agent"));
                Stream<Path> practices =
                        Files.walk(resolveResource("practices/catalog.yaml").getParent())) {
            instructions = Stream.concat(
                            agent.filter(Files::isRegularFile),
                            practices.filter(file -> file.endsWith("practice.md") || file.endsWith("catalog.yaml")))
                    .toList();
        }
        assertThat(instructions)
                .isNotEmpty()
                .allSatisfy(file -> assertThat(retired.matcher(Files.readString(file, StandardCharsets.UTF_8))
                                .find())
                        .as("%s uses a retired practice word", file)
                        .isFalse());
    }

    private static Path resolveResource(String relativePath) {
        Path candidate = Path.of("src/main/resources").resolve(relativePath);
        return Files.exists(candidate)
                ? candidate
                : Path.of("server/application/src/main/resources").resolve(relativePath);
    }
}

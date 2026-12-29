package de.tum.cit.aet.hephaestus.agentruns.practice;

import static org.assertj.core.api.Assertions.assertThat;

import de.tum.cit.aet.hephaestus.reviews.spi.Severity;
import de.tum.cit.aet.hephaestus.testconfig.BaseUnitTest;
import de.tum.cit.aet.hephaestus.workspaces.spi.AboutRole;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Arrays;
import java.util.List;
import java.util.regex.Pattern;
import org.junit.jupiter.api.Test;

class PracticeScriptContractSyncTest extends BaseUnitTest {
    private static List<String> values(String file, String name) throws IOException {
        var array = Pattern.compile("export const " + name + "\\s*=\\s*\\[([^]]*)]", Pattern.DOTALL)
                .matcher(Files.readString(library(file)));
        assertThat(array.find()).as("%s in %s", name, file).isTrue();
        return Pattern.compile("\"([^\"]+)\"")
                .matcher(array.group(1))
                .results()
                .map(match -> match.group(1))
                .toList();
    }

    private static Path library(String file) throws IOException {
        for (Path root = Path.of("").toAbsolutePath(); root != null; root = root.getParent()) {
            Path found = root.resolve("docker/agents/practice-scripts/lib").resolve(file);
            if (Files.isRegularFile(found)) return found;
        }
        throw new IOException("The workflow library has no " + file);
    }

    @Test
    void shouldUseTheSameSeveritiesAndRolesAsTheServer() throws IOException {
        assertThat(values("result.ts", "SEVERITIES"))
                .containsExactlyElementsOf(
                        Arrays.stream(Severity.values()).map(Enum::name).toList());
        assertThat(values("workflow.ts", "ROLES"))
                .containsExactlyElementsOf(
                        Arrays.stream(AboutRole.values()).map(Enum::name).toList());
    }
}

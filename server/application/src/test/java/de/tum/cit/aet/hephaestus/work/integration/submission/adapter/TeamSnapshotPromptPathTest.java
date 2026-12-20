package de.tum.cit.aet.hephaestus.work.integration.submission.adapter;

import static org.assertj.core.api.Assertions.assertThat;

import de.tum.cit.aet.hephaestus.testconfig.BaseUnitTest;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import org.junit.jupiter.api.Test;

/** The review prompt names the file where the team source stages a snapshot, and the path that a citation names. */
class TeamSnapshotPromptPathTest extends BaseUnitTest {

    @Test
    void shouldNameTheStagedSnapshotAndItsCitablePathInTheReviewPrompt() throws IOException {
        var prompt = Files.readString(orchestrator(), StandardCharsets.UTF_8);
        var staged = TeamItemSource.SNAPSHOT_PREFIX + "main.txt";

        assertThat(prompt)
                .contains("read the file `" + staged + "`")
                .contains("`path` `" + staged.substring("inputs/".length()) + "`");
    }

    private static Path orchestrator() {
        var candidate = Path.of("src/main/resources/agent/pi-orchestrator.md");
        return Files.exists(candidate)
                ? candidate
                : Path.of("server/application/src/main/resources/agent/pi-orchestrator.md");
    }
}

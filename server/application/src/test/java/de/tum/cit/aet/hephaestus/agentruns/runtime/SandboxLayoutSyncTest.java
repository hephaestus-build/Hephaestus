package de.tum.cit.aet.hephaestus.agentruns.runtime;

import static org.assertj.core.api.Assertions.assertThat;

import de.tum.cit.aet.hephaestus.testconfig.BaseUnitTest;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import org.junit.jupiter.api.Test;

/** The review program in the agent image must read the paths that the server stages. */
class SandboxLayoutSyncTest extends BaseUnitTest {
    private static final Path CAPTURE = Path.of("..", "..", "docker/agents/practice-scripts/host/capture.ts");

    @Test
    void shouldReadTheManifestAndTheCheckoutWhereTheServerStagesThem() throws IOException {
        assertThat(Files.readString(CAPTURE))
                .contains("\"" + SandboxLayout.MANIFEST_PATH + "\"")
                .contains("\"" + SandboxLayout.REPO_MOUNT_RELATIVE + ".git/HEAD\"");
    }
}

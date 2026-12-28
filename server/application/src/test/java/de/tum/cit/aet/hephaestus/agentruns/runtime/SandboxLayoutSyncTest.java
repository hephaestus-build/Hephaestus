package de.tum.cit.aet.hephaestus.agentruns.runtime;

import static org.assertj.core.api.Assertions.assertThat;

import de.tum.cit.aet.hephaestus.testconfig.BaseUnitTest;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.Objects;
import java.util.regex.Pattern;
import org.junit.jupiter.api.Test;

/**
 * Pins the literals that the TypeScript runtime repeats from {@link SandboxLayout}. The staged runners and the image's
 * gateway wrapper cannot import Java constants, so a value changed on one side only would pass every other test and
 * break each review at run time.
 */
class SandboxLayoutSyncTest extends BaseUnitTest {

    @Test
    void reviewUsesTheCapturedManifestAndRepositoryPaths() throws IOException {
        var runner = resource("agent/review-kind.js");
        var sources = resource("agent/pi-declared-sources.js");

        assertThat(runner).contains("\"" + SandboxLayout.MANIFEST_PATH + "\"");
        assertThat(constant(sources, "repository"))
                .isEqualTo("\"" + SandboxLayout.REPO_MOUNT_RELATIVE.replaceFirst("/$", "") + "\"");
    }

    @Test
    void shouldExitTheGatewayWrapperWithTheCodesAndGraceTheServerReads() throws IOException {
        String gateway = resource("agent/gateway-run.js");

        assertThat(constant(gateway, "EXIT_UPLOAD_FAILED"))
                .isEqualTo(Integer.toString(SandboxLayout.EXIT_UPLOAD_FAILED));
        assertThat(constant(gateway, "EXIT_WORK_TIMEOUT")).isEqualTo(Integer.toString(SandboxLayout.EXIT_WORK_TIMEOUT));
        assertThat(constant(gateway, "UPLOAD_GRACE_MS"))
                .isEqualTo(SandboxLayout.RESULT_UPLOAD_GRACE.toMinutes() + " * 60_000");
    }

    @Test
    void shouldExitTheWorkspaceInitializerWithTheCodeTheServerReads() throws IOException {
        String expected = Integer.toString(SandboxLayout.EXIT_WORKSPACE_UNPREPARED);

        assertThat(constant(resource("agent/gateway-init.js"), "EXIT_WORKSPACE_UNPREPARED"))
                .isEqualTo(expected);
    }

    /** The initializer of a {@code const} declaration, as written. */
    private static String constant(String source, String name) {
        var declaration = Pattern.compile("\\bconst " + name + " = ([^;\\n]+);").matcher(source);
        assertThat(declaration.find()).as("the source declares const %s", name).isTrue();
        return declaration.group(1);
    }

    private static String resource(String name) throws IOException {
        var input = Objects.requireNonNull(
                SandboxLayoutSyncTest.class.getClassLoader().getResourceAsStream(name), "the classpath holds " + name);
        try (input) {
            return new String(input.readAllBytes(), StandardCharsets.UTF_8);
        }
    }
}

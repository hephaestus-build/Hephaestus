package de.tum.cit.aet.hephaestus.agentruns.runtime;

import static org.assertj.core.api.Assertions.assertThat;

import de.tum.cit.aet.hephaestus.testconfig.BaseUnitTest;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.Objects;
import java.util.regex.Pattern;
import org.junit.jupiter.api.Test;

/** The TypeScript runner must use the paths that the server stages. */
class SandboxLayoutSyncTest extends BaseUnitTest {

    @Test
    void reviewUsesTheCapturedManifestAndRepositoryPaths() throws IOException {
        var runner = resource("agent/review-kind.js");

        assertThat(runner).contains("\"" + SandboxLayout.MANIFEST_PATH + "\"");
        assertThat(constant(runner, "repository"))
                .isEqualTo("\"" + SandboxLayout.REPO_MOUNT_RELATIVE.replaceFirst("/$", "") + "\"");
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

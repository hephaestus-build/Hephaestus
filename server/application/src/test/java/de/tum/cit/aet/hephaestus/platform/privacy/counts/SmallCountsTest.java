package de.tum.cit.aet.hephaestus.platform.privacy.counts;

import static org.assertj.core.api.Assertions.assertThat;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

@Tag("unit")
class SmallCountsTest {

    /** The webapp words the limit, and applies none: its number must be this one. */
    private static final Path WEBAPP_WORDING = Path.of("..", "..", "webapp", "src", "lib", "small-counts.ts");

    @Test
    void shouldWordTheSameLimitInTheWebapp() throws IOException {
        assertThat(Files.readString(WEBAPP_WORDING))
                .contains("export const SMALLEST_COUNT = " + SmallCounts.MINIMUM + ";");
    }
}

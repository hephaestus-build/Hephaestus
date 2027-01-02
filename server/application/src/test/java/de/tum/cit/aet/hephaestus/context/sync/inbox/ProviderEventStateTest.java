package de.tum.cit.aet.hephaestus.context.sync.inbox;

import static org.assertj.core.api.Assertions.assertThat;

import de.tum.cit.aet.hephaestus.testconfig.BaseUnitTest;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Arrays;
import java.util.regex.Pattern;
import org.junit.jupiter.api.Test;

/** {@code EnumColumnConstraintIntegrationTest} compares the same constants with the CHECK of the column. */
class ProviderEventStateTest extends BaseUnitTest {

    private static final Path PAGE = Path.of("../../docs/admin/webhook-ingestion-operations.mdx");

    private static final Pattern ROW = Pattern.compile("(?m)^\\| `(\\w+)` \\| \\S.*\\. \\|$");

    @Test
    void shouldGiveEachStateOneSentenceOnTheAdminPage() throws IOException {
        String section =
                Files.readString(PAGE).split("\n## States of an event\n", 2)[1].split("\n## ", 2)[0];
        assertThat(ROW.matcher(section).results().map(row -> row.group(1)))
                .containsExactlyElementsOf(Arrays.stream(ProviderEventState.values())
                        .map(ProviderEventState::name)
                        .toList());
    }
}

package de.tum.cit.aet.hephaestus.platform.errors;

import static org.assertj.core.api.Assertions.assertThat;

import de.tum.cit.aet.hephaestus.architecture.RepositoryFile;
import java.io.IOException;
import java.nio.file.Files;
import java.util.stream.Stream;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

/**
 * A problem's {@code type} URI ends in an anchor of the contributor guide, and the docs build refuses an address that
 * reaches no element. The pre-push hook runs this tier, so a new slug without its heading fails before CI does.
 */
@Tag("architecture")
class ProblemTypeDocsTest {

    @Test
    void shouldGiveEveryProblemTypeAHeadingInTheGuide() throws IOException {
        String guide = Files.readString(RepositoryFile.of("docs/contributor/api-error-handling.mdx"));

        assertThat(Stream.of(ProblemType.values()).map(ProblemType::slug))
                .allSatisfy(slug -> assertThat(guide).contains("\n### " + slug + "\n"));
    }
}

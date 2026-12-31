package de.tum.cit.aet.hephaestus.architecture;

import static org.assertj.core.api.Assertions.assertThat;

import com.tngtech.archunit.core.domain.JavaClass;
import de.tum.cit.aet.hephaestus.reviews.spi.EvidenceCitation;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.stream.Collectors;
import java.util.stream.Stream;
import org.junit.jupiter.api.Test;

/**
 * The stored quote of the work stays exact, because it is compared with the work, and it can hold a key that was
 * committed. So only the named classes read it: they compare it with the captured work. A class that shows a
 * quote to people takes {@link EvidenceCitation#shownQuote()} or an {@code EvidenceCitationDTO}.
 *
 * <p>The second test finds the name of the JSON field in the source. A class that hands on the whole stored JSON of a
 * citation names no field, and no test here finds it.
 */
class ExactQuoteReadersArchitectureTest extends HephaestusArchitectureTest {
    private static final String BASE = "de.tum.cit.aet.hephaestus.";
    private static final Path PRODUCTION_SOURCES = Path.of("src/main/java");

    @Test
    void shouldLetOnlyTheNamedReadersReadTheExactQuote() {
        var quote = classes.get(EvidenceCitation.class).getMethod("quote");
        var readers = Stream.concat(quote.getCallsOfSelf().stream(), quote.getReferencesToSelf().stream())
                .map(access -> access.getOriginOwner())
                .filter(HephaestusArchitectureTest::inProduction)
                .map(JavaClass::getFullName)
                .collect(Collectors.toSet());

        assertThat(readers)
                .containsExactlyInAnyOrder(
                        BASE + "reviews.result.OpenEvidence",
                        // Writes the row of each quote, and makes the citation of a stored result again.
                        BASE + "reviews.result.ResultProofMapper",
                        BASE + "reviews.review.report.ProblemComparison",
                        // Looks for the quote of an earlier problem in the newer version of the work.
                        BASE + "reviews.runtime.PinnedTextProbe");
    }

    @Test
    void shouldLetOnlyTheNamedReadersNameTheQuoteInJson() throws IOException {
        try (Stream<Path> files = Files.walk(PRODUCTION_SOURCES)) {
            var naming = files.filter(path -> path.toString().endsWith(".java"))
                    .filter(path -> read(path).contains("\"quote\""))
                    .map(path -> PRODUCTION_SOURCES.relativize(path).toString().replace('\\', '/'))
                    .toList();
            String base = BASE.replace('.', '/');
            assertThat(naming)
                    .containsExactlyInAnyOrder(
                            base + "reviews/review/admission/CitationVerification.java",
                            // The journal names the shown quote of a place, which is not the exact one.
                            base + "reviews/step/ReviewStepContent.java",
                            base + "reviews/trace/ReviewStepsService.java",
                            // The runtime names the quote of a judgment, and Hephaestus checks it against the source.
                            base + "reviews/runtime/RuntimeProtocol.java",
                            base + "reviews/runtime/RunJudgment.java",
                            base + "work/evidence/pin/EvidenceCoverage.java",
                            // A run learns the quotes of the problems that the item already has.
                            base + "reviews/runtime/KnownWork.java",
                            // The column, and the erasure and the export of what it holds.
                            base + "reviews/model/Evidence.java",
                            base + "mentoring/adapter/privacy/PracticesPersonDataCatalog.java");
        }
    }

    private static String read(Path path) {
        try {
            return Files.readString(path);
        } catch (IOException failure) {
            throw new UncheckedIOException(failure);
        }
    }
}

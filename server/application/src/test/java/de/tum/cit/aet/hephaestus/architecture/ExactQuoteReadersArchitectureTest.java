package de.tum.cit.aet.hephaestus.architecture;

import static org.assertj.core.api.Assertions.assertThat;

import com.tngtech.archunit.core.domain.JavaClass;
import de.tum.cit.aet.hephaestus.reviews.checks.spi.EvidenceCitation;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.regex.Pattern;
import java.util.stream.Collectors;
import java.util.stream.Stream;
import org.junit.jupiter.api.Test;

/**
 * The stored quote of the work stays exact, because it is compared with the work, and it can hold a key that was
 * committed. So only the named classes read it: they compare it with the captured work. A class that shows a
 * quote to people takes {@link EvidenceCitation#shownQuote()} or an {@code EvidenceCitationDTO}.
 *
 * <p>The second test finds the JSON field name and SQL that converts evidence rows to JSON. It cannot see a
 * class that passes on JSON it received from another class.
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
                        BASE + "reviews.runs.checks.OpenEvidence",
                        // Writes the row of each quote, and makes the citation of a stored check again.
                        BASE + "reviews.findings.CheckProofMapper",
                        BASE + "reviews.findings.report.ProblemComparison",
                        // Stores the words that an answer rests on.
                        BASE + "reviews.runs.RunResults$Answers",
                        // Looks for the quote of an earlier problem in the newer version of the work.
                        BASE + "reviews.runs.PinnedTextProbe");
    }

    private static final Pattern EVIDENCE_ROWS = Pattern.compile("(?i)\\b(?:from|join)\\s+(?:public\\.)?evidence\\b");
    private static final Pattern ROW_JSON = Pattern.compile("(?i)\\b(?:to_jsonb?|row_to_json)\\s*\\(");

    private static boolean readsQuote(String source) {
        return source.contains("\"quote\"")
                || (EVIDENCE_ROWS.matcher(source).find()
                        && ROW_JSON.matcher(source).find());
    }

    @Test
    void shouldSeeAnExportOfWholeEvidenceRowsWithoutTheFieldName() {
        assertThat(readsQuote("SELECT to_jsonb(proof) FROM evidence proof")).isTrue();
        assertThat(readsQuote("select row_to_json(x) from public.evidence as x"))
                .isTrue();
        assertThat(readsQuote("select id from evidence")).isFalse();
    }

    @Test
    void shouldLetOnlyTheNamedReadersNameTheQuoteInJson() throws IOException {
        try (Stream<Path> files = Files.walk(PRODUCTION_SOURCES)) {
            var naming = files.filter(path -> path.toString().endsWith(".java"))
                    .filter(path -> readsQuote(read(path)))
                    .map(path -> PRODUCTION_SOURCES.relativize(path).toString().replace('\\', '/'))
                    .toList();
            String base = BASE.replace('.', '/');
            assertThat(naming)
                    .containsExactlyInAnyOrder(
                            base + "reviews/evidence/admission/CitationVerification.java",
                            // The runtime names the quote of an answer, and Hephaestus checks it against the source.
                            base + "reviews/runs/RuntimeProtocol.java",
                            base + "reviews/runs/RunQuotes.java",
                            // Shows the column only to who can open the work, and without the value of a key.
                            base + "reviews/runs/checks/ReviewAnswersRepository.java",
                            base + "context/evidence/pin/EvidenceCoverage.java",
                            // A run learns the quotes of the problems that the item already has.
                            base + "reviews/runs/KnownWork.java",
                            // The column, and the erasure and the export of what it holds.
                            base + "reviews/evidence/model/Evidence.java",
                            base + "mentoring/privacy/adapter/PracticesPersonDataCatalog.java");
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

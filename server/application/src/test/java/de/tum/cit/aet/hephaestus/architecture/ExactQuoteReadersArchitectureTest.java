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
 * committed. So only the named classes read it: they compare it, or they give it to the composer. A class that shows a
 * quote to people takes {@link EvidenceCitation#shownQuote()} or an {@code EvidenceCitationDTO}.
 *
 * <p>The second test finds the name of the JSON field in the source. A class that hands on the whole stored JSON of a
 * citation names no field, and no test here finds it.
 */
class ExactQuoteReadersArchitectureTest extends HephaestusArchitectureTest {
    private static final String BASE = "de.tum.cit.aet.hephaestus.";
    private static final Path PRODUCTION_SOURCES = Path.of("src/main/java");

    @Test
    void shouldLetOnlyWhatComparesOrComposesReadTheExactQuote() {
        var quote = classes.get(EvidenceCitation.class).getMethod("quote");
        var readers = Stream.concat(quote.getCallsOfSelf().stream(), quote.getReferencesToSelf().stream())
                .map(access -> access.getOriginOwner())
                .filter(HephaestusArchitectureTest::inProduction)
                .map(JavaClass::getFullName)
                .collect(Collectors.toSet());

        assertThat(readers)
                .containsExactlyInAnyOrder(
                        BASE + "reviews.answers.ReviewAnswers$Capture",
                        BASE + "reviews.review.admission.CapturedQuoteProbe",
                        BASE + "reviews.review.report.ProblemComparison",
                        BASE + "mentor.feedback.text.FeedbackTextPolicy",
                        BASE + "mentor.handler.AdmittedResultProjectionService");
    }

    @Test
    void shouldLetOnlyWhatComparesOrComposesNameTheQuoteInJson() throws IOException {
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
                            // Export finds citations to drop others' "by" without reading the quoted text.
                            base + "mentor/adapter/privacy/CapturedPersonDataContributor.java",
                            base + "mentor/composer/CompositionSessions.java",
                            base + "mentor/composer/PrivateFeedback.java");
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

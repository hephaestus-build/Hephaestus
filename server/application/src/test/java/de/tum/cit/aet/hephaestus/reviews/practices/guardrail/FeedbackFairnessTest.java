package de.tum.cit.aet.hephaestus.reviews.practices.guardrail;

import static de.tum.cit.aet.hephaestus.reviews.practices.guardrail.GuardrailFixtures.VERSION;
import static org.assertj.core.api.Assertions.assertThat;

import de.tum.cit.aet.hephaestus.reviews.practices.spi.Severity;
import de.tum.cit.aet.hephaestus.testconfig.BaseUnitTest;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.Test;

class FeedbackFairnessTest extends BaseUnitTest {
    @Test
    void shouldRequireTheSameProblemsWhenTwoDevelopersHaveTheSameObservations() {
        var ada = required(UUID.randomUUID(), 7L);
        var ben = required(UUID.randomUUID(), 8L);

        assertThat(ada).isEqualTo(ben);
        assertThat(ada)
                .extracting(entry -> entry.label())
                .containsExactly("Secret in the diff", "Untested branch", "Unhandled error");
    }

    /** The required problems of one review of one developer, by what a reader sees: severity, label and statement. */
    private static List<Seen> required(UUID review, long developer) {
        var problems = List.of(
                GuardrailFixtures.of(review, developer, Severity.MINOR, "Vague commit message"),
                GuardrailFixtures.of(review, developer, Severity.MAJOR, "Untested branch"),
                GuardrailFixtures.of(review, developer, Severity.CRITICAL, "Secret in the diff"),
                GuardrailFixtures.of(review, developer, Severity.MAJOR, "Unhandled error"));
        var facts =
                new WorkCopyFacts(review, developer, VERSION, null, null, problems, Map.of(), GuardrailFixtures.HOSTS);
        return EligibleSet.of(facts).required().stream()
                .map(problem -> new Seen(problem.severity(), problem.label(), problem.statement()))
                .toList();
    }

    private record Seen(Severity severity, String label, String statement) {}
}

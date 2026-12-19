package de.tum.cit.aet.hephaestus.reviews.practices.review.admission;

import static org.assertj.core.api.Assertions.assertThatThrownBy;

import de.tum.cit.aet.hephaestus.reviews.practices.spi.ReviewStopReason;
import de.tum.cit.aet.hephaestus.testconfig.BaseUnitTest;
import java.util.List;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import tools.jackson.databind.json.JsonMapper;

class SubmissionContractTest extends BaseUnitTest {
    @ParameterizedTest
    @CsvSource({"Bad_slug, 2, v1, practice slug", "clear-names, 02, v1, item id", "clear-names, 2, ' ', item version"})
    void shouldRejectAnInvalidAssignmentReference(String slug, String id, String version, String field) {
        assertThatThrownBy(
                        () -> new SubmittedResultDTO(slug, id, version, new JsonMapper().createObjectNode(), List.of()))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessage("Invalid " + field);
    }

    @Test
    void shouldRejectAnOversizedItemVersion() {
        assertThatThrownBy(() -> new SubmittedResultDTO(
                        "clear-names", "2", "v".repeat(1025), new JsonMapper().createObjectNode(), List.of()))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessage("Invalid item version");
    }

    @Test
    void shouldAllowOnlyExecutionStopsForNamedPractices() {
        assertThatThrownBy(() -> new RuntimeNonResultDTO("Bad_slug", ReviewStopReason.DEADLINE))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessage("Invalid practice slug");
        assertThatThrownBy(() -> new RuntimeNonResultDTO("clear-names", ReviewStopReason.RESULT_WITHHELD))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("execution stop reason");
    }
}

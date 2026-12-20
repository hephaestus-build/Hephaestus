package de.tum.cit.aet.hephaestus.reviews.practices.mcp;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import de.tum.cit.aet.hephaestus.core.mcp.McpTools;
import de.tum.cit.aet.hephaestus.reviews.practices.spi.ReviewListSort;
import de.tum.cit.aet.hephaestus.reviews.practices.spi.ReviewQueueState;
import de.tum.cit.aet.hephaestus.reviews.practices.spi.ReviewStatus;
import jakarta.validation.Validation;
import jakarta.validation.Validator;
import jakarta.validation.ValidatorFactory;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.springframework.web.server.ResponseStatusException;
import tools.jackson.databind.json.JsonMapper;

/** {@code list_reviews} reads the handler's filters from its arguments, and names the argument that it refuses. */
@Tag("unit")
class ListReviewsToolArgumentsTest {

    private static final JsonMapper JSON =
            McpTools.withNulls(JsonMapper.builder().build());
    private static final ValidatorFactory VALIDATION = Validation.buildDefaultValidatorFactory();
    private static final Validator VALIDATOR = VALIDATION.getValidator();

    @AfterAll
    static void close() {
        VALIDATION.close();
    }

    private static ListReviewsTool.Arguments read(Map<String, Object> arguments) {
        return McpTools.input(JSON, VALIDATOR, arguments, ListReviewsTool.Arguments.class);
    }

    @Test
    void shouldReadEveryFilter() {
        var input = read(Map.of(
                "page", 2,
                "status", List.of("FAILED", "PARTIAL"),
                "queueState", "WAITING",
                "itemId", "42",
                "practiceSlug", "small-pull-requests",
                "from", "2026-11-01T00:00:00Z",
                "to", "2026-11-30T00:00:00Z",
                "sort", "OLDEST"));

        assertThat(input.page()).isEqualTo(2);
        assertThat(input.status()).containsExactly(ReviewStatus.FAILED, ReviewStatus.PARTIAL);
        assertThat(input.queueState()).isEqualTo(ReviewQueueState.WAITING);
        assertThat(input.itemId()).isEqualTo(42L);
        assertThat(input.practiceSlug()).isEqualTo("small-pull-requests");
        assertThat(input.from()).isEqualTo(Instant.parse("2026-11-01T00:00:00Z"));
        assertThat(input.to()).isEqualTo(Instant.parse("2026-11-30T00:00:00Z"));
        assertThat(input.sort()).isEqualTo(ReviewListSort.OLDEST);
    }

    @Test
    void shouldReadNoArgumentsAsTheNewestPageOfAllReviews() {
        var input = read(Map.of());

        assertThat(input.page()).isNull();
        assertThat(input.status()).isNull();
        assertThat(input.itemId()).isNull();
        assertThat(input.sort()).isNull();
    }

    @Test
    void shouldNameTheArgumentThatHasTheWrongShape() {
        assertThatThrownBy(() -> read(Map.of("status", List.of("STUCK"))))
                .isInstanceOf(ResponseStatusException.class)
                .hasMessageContaining("status");
    }

    @Test
    void shouldRefuseANegativePage() {
        assertThatThrownBy(() -> read(Map.of("page", -1)))
                .isInstanceOf(ResponseStatusException.class)
                .hasMessageContaining("page");
    }
}

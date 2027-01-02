package de.tum.cit.aet.hephaestus.evaluation.traces;

import static org.assertj.core.api.Assertions.assertThat;

import de.tum.cit.aet.hephaestus.accounts.clients.mcp.McpResultSize;
import de.tum.cit.aet.hephaestus.evaluation.traces.dto.ReviewCallDTO;
import de.tum.cit.aet.hephaestus.evaluation.traces.dto.ReviewCallsDTO;
import de.tum.cit.aet.hephaestus.evaluation.traces.step.ReviewStepKind;
import de.tum.cit.aet.hephaestus.evaluation.traces.step.ReviewStepView;
import de.tum.cit.aet.hephaestus.reviews.history.dto.ReviewContentState;
import java.time.Instant;
import java.util.List;
import java.util.UUID;
import java.util.stream.IntStream;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

@Tag("unit")
class ReviewCallPageTest {
    private static final Instant AT = Instant.parse("2026-11-30T12:00:00.123456Z");

    @Test
    void shouldFitAPageOfStepsInTheBudgetAndPageThem() {
        var rows = IntStream.range(0, ListReviewCallsTool.PAGE_SIZE + 3)
                .mapToObj(index -> new ReviewCallDTO(
                        UUID.randomUUID(),
                        "a".repeat(64),
                        UUID.randomUUID(),
                        Integer.MAX_VALUE,
                        ReviewStepKind.WORKFLOW,
                        List.of("s".repeat(64)),
                        "p".repeat(128),
                        "l".repeat(512),
                        ReviewStepView.State.STOPPED,
                        null,
                        null,
                        null,
                        AT,
                        AT,
                        AT,
                        Long.MAX_VALUE,
                        Long.MAX_VALUE,
                        Long.MAX_VALUE,
                        Long.MAX_VALUE,
                        null,
                        Integer.MAX_VALUE,
                        null,
                        ReviewCallDTO.ContentState.KEPT))
                .toList();
        var found = new ReviewCallsDTO(UUID.randomUUID(), ReviewContentState.SHOWN, rows, List.of());

        var first = ListReviewCallsTool.page(found, 0);
        var last = ListReviewCallsTool.page(found, 1);

        assertThat(first.calls()).hasSize(ListReviewCallsTool.PAGE_SIZE).allSatisfy(step -> {
            assertThat(step.practiceSlugs()).containsExactly("s".repeat(64));
            assertThat(step.label()).isEqualTo("l".repeat(512));
        });
        assertThat(first.hasMore()).isTrue();
        assertThat(McpResultSize.bytes(first)).isLessThan(McpResultSize.BUDGET_BYTES);
        assertThat(last.calls()).hasSize(3);
        assertThat(last.hasMore()).isFalse();
        assertThat(ListReviewCallsTool.page(found, Integer.MAX_VALUE).calls()).isEmpty();
    }
}

package de.tum.cit.aet.hephaestus.evaluation.traces;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import de.tum.cit.aet.hephaestus.evaluation.traces.dto.ReviewCallDTO;
import de.tum.cit.aet.hephaestus.reviews.history.ReviewCallAccess;
import de.tum.cit.aet.hephaestus.reviews.history.dto.ReviewContentState;
import de.tum.cit.aet.hephaestus.reviews.runs.RunCall;
import java.time.Instant;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.json.JsonMapper;

@Tag("unit")
class TraceCallsTest {
    private final ReviewCallAccess records = mock(ReviewCallAccess.class);
    private final JsonMapper json = JsonMapper.builder().build();
    private final TraceCalls calls = new TraceCalls(records, json);
    private final UUID review = UUID.randomUUID();

    @Test
    void shouldReturnNoCallsWhenTheReaderCannotOpenTheReview() {
        when(records.ofReview(1, review, 2)).thenReturn(null);
        var page = calls.ofReview(1, review, 2);
        assertThat(page.contentState()).isEqualTo(ReviewContentState.HIDDEN);
        assertThat(page.calls()).isEmpty();
    }

    @Test
    void shouldLinkOnlyTheKeptAttemptToItsStep() {
        var id = UUID.randomUUID();
        var run = UUID.randomUUID();
        var call = new RunCall(id, run, "key", 2, Instant.EPOCH, null, null, null, null, null, 0, 0, 0, null, "step");
        var kept = new RunCall.Read(call, RunCall.Content.KEPT);
        when(records.ofReview(1, review, 2)).thenReturn(List.of(kept));
        when(records.one(1, review, id, 2)).thenReturn(kept, new RunCall.Read(call, RunCall.Content.HIDDEN));
        var row = calls.ofReview(1, review, 2).calls().getFirst();
        var detail = calls.one(1, review, id, 2);
        assertThat(detail.call()).isEqualTo(row);
        assertThat(detail.answer())
                .isEqualTo(json.createObjectNode().put("run", run.toString()).put("detailId", "step"));
        var hidden = calls.one(1, review, id, 2);
        assertThat(hidden.call().contentState()).isEqualTo(ReviewCallDTO.ContentState.HIDDEN);
        assertThat(hidden.answer()).isNull();
    }
}

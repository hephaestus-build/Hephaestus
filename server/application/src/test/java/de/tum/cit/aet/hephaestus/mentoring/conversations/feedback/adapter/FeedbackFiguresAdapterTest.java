package de.tum.cit.aet.hephaestus.mentoring.conversations.feedback.adapter;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import de.tum.cit.aet.hephaestus.mentoring.conversations.contract.FeedbackFigures.ForResearch;
import de.tum.cit.aet.hephaestus.platform.privacy.spi.OwnerScope;
import de.tum.cit.aet.hephaestus.testconfig.BaseUnitTest;
import java.time.Instant;
import java.util.Arrays;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.stream.IntStream;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;

/**
 * The feedback part answers nothing when the window holds more than the limit, and what only the person may know leaves
 * Hephaestus in a form that does not tell it.
 */
class FeedbackFiguresAdapterTest extends BaseUnitTest {
    private final ResearchFeedbackRepository rows = mock(ResearchFeedbackRepository.class);

    private static UUID[] keys(int count) {
        return IntStream.range(0, count).mapToObj(n -> new UUID(0, n + 1L)).toArray(UUID[]::new);
    }

    /** At most {@code limit} of the {@code stored} keys, as the database answers. */
    private void serve(UUID... stored) {
        when(rows.inWindow(anyLong(), any(), any(), any(), anyLong())).thenAnswer(call -> {
            long limit = call.getArgument(4);
            return Arrays.stream(stored)
                    .limit(limit)
                    .map(id -> new ResearchFeedbackRepository.Shared(id, id, 11, 1, id, id, Instant.EPOCH))
                    .toList();
        });
    }

    @Test
    void shouldReadAWindowThatHoldsExactlyTheLimit() {
        serve(keys(3));

        assertThat(read(3)).isPresent();

        var read = ArgumentCaptor.forClass(UUID[].class);
        verify(rows).responses(eq(7L), read.capture());
        assertThat(read.getValue()).containsExactly(keys(3));
    }

    @Test
    void shouldAnswerNothingForAWindowOverTheLimit() {
        serve(keys(4));

        assertThat(read(3)).isEmpty();

        verify(rows, never()).responses(anyLong(), any());
    }

    @Test
    void shouldGiveADisagreementAsNoResolution() {
        assertThat(exportedResolution("DISAGREE")).isNull();
        assertThat(exportedResolution("ADDRESSED")).isEqualTo("ADDRESSED");
    }

    private @Nullable String exportedResolution(String stored) {
        var row = mock(ResearchFeedbackRepository.ResponseRow.class);
        when(row.getResolution()).thenReturn(stored);
        serve(keys(1));
        when(rows.responses(anyLong(), any())).thenReturn(List.of(row));

        return readAll().responses().getFirst().resolution();
    }

    private ForResearch readAll() {
        return read(5).orElseThrow();
    }

    private Optional<ForResearch> read(int limit) {
        return new FeedbackFiguresAdapter(rows, mock(OwnerScope.class))
                .forResearch(
                        7L,
                        Set.of(1L),
                        Instant.parse("2026-01-01T00:00:00Z"),
                        Instant.parse("2026-02-01T00:00:00Z"),
                        limit);
    }
}

package de.tum.cit.aet.hephaestus.mentor.feedback.adapter;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import de.tum.cit.aet.hephaestus.mentor.contract.MentorFigures.ForResearch;
import de.tum.cit.aet.hephaestus.mentor.spi.FeedbackStopReason;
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
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;
import org.mockito.ArgumentCaptor;

/**
 * The feedback part answers nothing when the window holds more than the limit, and what only the person may know leaves
 * the Mentor in a form that does not tell it.
 */
class MentorFiguresAdapterTest extends BaseUnitTest {
    private final ResearchFeedbackRepository rows = mock(ResearchFeedbackRepository.class);

    private static UUID[] keys(int count) {
        return IntStream.range(0, count).mapToObj(n -> new UUID(0, n + 1L)).toArray(UUID[]::new);
    }

    /** At most {@code limit} of the {@code stored} keys, as the database answers. */
    private void serve(UUID... stored) {
        when(rows.idsInWindow(anyLong(), any(), any(), any(), anyLong())).thenAnswer(call -> {
            long limit = call.getArgument(4);
            return Arrays.stream(stored).limit(limit).toList();
        });
    }

    @Test
    void shouldReadAWindowThatHoldsExactlyTheLimit() {
        serve(keys(3));

        assertThat(read(3)).isPresent();

        var read = ArgumentCaptor.forClass(UUID[].class);
        verify(rows).feedback(eq(7L), read.capture());
        assertThat(read.getValue()).containsExactly(keys(3));
        verify(rows).basis(eq(7L), any());
        verify(rows).decisions(eq(7L), any());
        verify(rows).responses(eq(7L), any());
    }

    @Test
    void shouldAnswerNothingForAWindowOverTheLimit() {
        serve(keys(4));

        assertThat(read(3)).isEmpty();

        verify(rows, never()).feedback(anyLong(), any());
    }

    @ParameterizedTest
    @EnumSource(
            value = FeedbackStopReason.class,
            names = {
                "REACTED_DISAGREE",
                "REACTED_NOT_APPLICABLE",
                "NOTHING_NEW",
                "REPEATS_DELIVERED_NOTE",
                "COMPOSER_WITHHELD",
                "NO_AI",
                "DELIVERY_OFF",
                "PERSON_SUPPRESSED",
                "RECIPIENT_UNAVAILABLE",
                "CONSENT_WITHHELD"
            })
    void shouldGiveOneReasonForFeedbackThatThePersonOrNobodyHeldBack(FeedbackStopReason stored) {
        assertThat(exportedStopReason(stored.name())).isEqualTo("NOT_SENT_AGAIN");
    }

    @Test
    void shouldGiveOtherStopReasonsAsStoredAndAnUnknownOneAsNone() {
        assertThat(exportedStopReason("VOLUME_CAPPED")).isEqualTo("VOLUME_CAPPED");
        assertThat(exportedStopReason("ITEM_MERGED")).isEqualTo("ITEM_MERGED");
        assertThat(exportedStopReason("A_REASON_OF_A_NEWER_RELEASE")).isNull();
        assertThat(exportedStopReason(null)).isNull();
    }

    @Test
    void shouldGiveADisagreementAsNoResolution() {
        assertThat(exportedResolution("DISAGREE")).isNull();
        assertThat(exportedResolution("ADDRESSED")).isEqualTo("ADDRESSED");
    }

    private @Nullable String exportedStopReason(@Nullable String stored) {
        var row = mock(ResearchFeedbackRepository.FeedbackRow.class);
        when(row.getStopReason()).thenReturn(stored);
        serve(keys(1));
        when(rows.feedback(anyLong(), any())).thenReturn(List.of(row));

        return readAll().feedback().getFirst().stopReason();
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
        return new MentorFiguresAdapter(rows, mock(DeliveredFeedbackRepository.class))
                .forResearch(
                        7L,
                        Set.of(1L),
                        Instant.parse("2026-01-01T00:00:00Z"),
                        Instant.parse("2026-02-01T00:00:00Z"),
                        limit);
    }
}

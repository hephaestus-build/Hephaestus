package de.tum.cit.aet.hephaestus.mentor.feedback.adapter;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.lenient;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import de.tum.cit.aet.hephaestus.mentor.feedback.FeedbackRepository;
import de.tum.cit.aet.hephaestus.mentor.spi.FeedbackStopReason;
import de.tum.cit.aet.hephaestus.operations.research.spi.ResearchRows;
import de.tum.cit.aet.hephaestus.operations.research.spi.ResearchWindow;
import de.tum.cit.aet.hephaestus.testconfig.BaseUnitTest;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Collection;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import java.util.stream.IntStream;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;
import org.mockito.ArgumentCaptor;
import org.springframework.http.HttpStatus;
import org.springframework.web.server.ResponseStatusException;

/**
 * The feedback part reads candidates in pages of keys and counts only what the audience rule admits, so a window is
 * refused at the first admitted row over the limit and never because of the candidates that the rule drops. What only
 * the person may know leaves the Mentor in a form that does not tell it.
 */
class ResearchFeedbackAdapterTest extends BaseUnitTest {
    private static final ResearchWindow WINDOW = new ResearchWindow(
            7L, List.of(1L), Instant.parse("2026-01-01T00:00:00Z"), Instant.parse("2026-02-01T00:00:00Z"));

    private final ResearchFeedbackRepository rows = mock(ResearchFeedbackRepository.class);
    private final FeedbackRepository feedback = mock(FeedbackRepository.class);

    private static List<UUID> keys(int count) {
        return IntStream.range(0, count).mapToObj(n -> new UUID(0, n + 1L)).toList();
    }

    /** Serves {@code all} in pages after the key that the caller names, as the database does. */
    private void serve(List<UUID> all, int page) {
        lenient()
                .when(rows.firstCandidates(anyLong(), any(), any(), any(), eq(page)))
                .thenAnswer(call -> all.stream().limit(page).toList());
        lenient()
                .when(rows.candidatesAfter(anyLong(), any(), any(), any(), any(), eq(page)))
                .thenAnswer(call -> {
                    UUID after = call.getArgument(4);
                    return all.stream()
                            .filter(key -> key.compareTo(after) > 0)
                            .limit(page)
                            .toList();
                });
    }

    private void admit(Set<UUID> admitted) {
        when(feedback.findShownIds(anyLong(), any())).thenAnswer(call -> {
            Collection<UUID> asked = call.getArgument(1);
            return asked.stream().filter(admitted::contains).toList();
        });
    }

    @Test
    void shouldReadOnlyTheAdmittedFeedbackAcrossPageBoundaries() {
        var all = keys(7);
        // Pages of three: [1 2 3] [4 5 6] [7]. A team review's feedback sits on both sides of each boundary.
        var admitted = Set.of(all.get(0), all.get(3), all.get(5), all.get(6));
        serve(all, 3);
        admit(admitted);
        when(rows.feedback(anyLong(), any())).thenReturn(List.of());
        var adapter = new ResearchFeedbackAdapter(rows, feedback, 3, 100);

        adapter.read(WINDOW, new ResearchRows());

        var read = ArgumentCaptor.forClass(UUID[].class);
        verify(rows).feedback(eq(7L), read.capture());
        assertThat(read.getValue()).containsExactly(all.get(0), all.get(3), all.get(5), all.get(6));
        verify(rows).basis(eq(7L), any());
        verify(rows).decisions(eq(7L), any());
        verify(rows).responses(eq(7L), any());
        // The first page has no lower key, so a key that sorts first is read.
        verify(rows).firstCandidates(anyLong(), any(), any(), any(), eq(3));
        verify(rows, times(2)).candidatesAfter(anyLong(), any(), any(), any(), any(), eq(3));
    }

    @Test
    void shouldCountNoCandidateThatTheAudienceRuleDrops() {
        // Eleven candidates, two admitted: a limit of three is not exceeded, however many candidates there are.
        var all = keys(11);
        serve(all, 4);
        admit(Set.of(all.get(2), all.get(9)));
        when(rows.feedback(anyLong(), any())).thenReturn(List.of());

        new ResearchFeedbackAdapter(rows, feedback, 4, 3).read(WINDOW, new ResearchRows());

        var read = ArgumentCaptor.forClass(UUID[].class);
        verify(rows).feedback(eq(7L), read.capture());
        assertThat(read.getValue()).containsExactly(all.get(2), all.get(9));
    }

    @Test
    void shouldReadAWindowThatHoldsExactlyTheLimit() {
        // The admitted rows fill the first page and the limit. The pages after it hold only dropped candidates.
        var all = keys(7);
        serve(all, 3);
        admit(new HashSet<>(all.subList(0, 3)));
        when(rows.feedback(anyLong(), any())).thenReturn(List.of());

        new ResearchFeedbackAdapter(rows, feedback, 3, 3).read(WINDOW, new ResearchRows());

        var read = ArgumentCaptor.forClass(UUID[].class);
        verify(rows).feedback(eq(7L), read.capture());
        assertThat(read.getValue()).containsExactlyElementsOf(all.subList(0, 3));
        verify(rows, times(2)).candidatesAfter(anyLong(), any(), any(), any(), any(), eq(3));
    }

    @Test
    void shouldRefuseTheWindowAtTheFirstAdmittedRowOverTheLimit() {
        // Every candidate is admitted, the limit is five and a page holds three: the second page holds the sixth row.
        var all = keys(30);
        serve(all, 3);
        admit(new HashSet<>(all));
        var adapter = new ResearchFeedbackAdapter(rows, feedback, 3, 5);

        assertThatThrownBy(() -> adapter.read(WINDOW, new ResearchRows()))
                .isInstanceOfSatisfying(
                        ResponseStatusException.class,
                        refused -> assertThat(refused.getStatusCode()).isEqualTo(HttpStatus.UNPROCESSABLE_CONTENT))
                .hasMessageContaining("too many records");

        // The pages after the one that crossed the limit are never read, and no row is materialized.
        verify(rows).firstCandidates(anyLong(), any(), any(), any(), eq(3));
        verify(rows).candidatesAfter(anyLong(), any(), any(), any(), any(), eq(3));
        verify(rows, never()).feedback(anyLong(), any());
        verify(feedback, times(2)).findShownIds(eq(7L), any());
    }

    @Test
    void shouldReadNoFeedbackOfAnEmptyWindow() {
        serve(new ArrayList<>(), 3);
        when(rows.feedback(anyLong(), any())).thenReturn(List.of());

        new ResearchFeedbackAdapter(rows, feedback, 3, 5).read(WINDOW, new ResearchRows());

        verify(rows).firstCandidates(anyLong(), any(), any(), any(), eq(3));
        verify(rows, never()).candidatesAfter(anyLong(), any(), any(), any(), any(), eq(3));
        verify(feedback, never()).findShownIds(anyLong(), any());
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
        serve(new ArrayList<>(), 3);
        when(rows.feedback(anyLong(), any())).thenReturn(List.of(row));

        return readAll().feedback().getFirst().stopReason();
    }

    private @Nullable String exportedResolution(String stored) {
        var row = mock(ResearchFeedbackRepository.ResponseRow.class);
        when(row.getResolution()).thenReturn(stored);
        serve(new ArrayList<>(), 3);
        when(rows.responses(anyLong(), any())).thenReturn(List.of(row));

        return readAll().responses().getFirst().resolution();
    }

    private ResearchRows readAll() {
        var read = new ResearchRows();
        new ResearchFeedbackAdapter(rows, feedback, 3, 5).read(WINDOW, read);
        return read;
    }
}

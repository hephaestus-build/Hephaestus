package de.tum.cit.aet.hephaestus.reviews.adapter;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.Mockito.inOrder;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import de.tum.cit.aet.hephaestus.accounts.privacy.spi.ConversationContextLocks;
import de.tum.cit.aet.hephaestus.reviews.result.ResultRepository;
import de.tum.cit.aet.hephaestus.reviews.review.report.ScanReportService;
import de.tum.cit.aet.hephaestus.reviews.spi.AdviceStaleCause;
import de.tum.cit.aet.hephaestus.reviews.spi.FeedbackErasure;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

/**
 * Reviews locks the results in id order, then the mentor erases the feedback that cites them, then Reviews deletes the
 * results: the order that composition takes them in.
 */
@Tag("unit")
class DerivedResultEraserOrderTest {
    private static final long WORKSPACE = 7L;

    private final PracticesPrivacyRepository rows = mock(PracticesPrivacyRepository.class);
    private final FeedbackErasure erasure = mock(FeedbackErasure.class);
    private final ScanReportService reports = mock(ScanReportService.class);
    private final ResultRepository results = mock(ResultRepository.class);
    private final ConversationContextLocks context = mock(ConversationContextLocks.class);
    private final DerivedResultEraser eraser = new DerivedResultEraser(rows, erasure, reports, results, context);

    @Test
    void shouldEraseTheFeedbackBetweenTheResultLocksAndTheResultDelete() {
        var ids = List.of(UUID.randomUUID(), UUID.randomUUID());
        var selected = ids.toArray(UUID[]::new);
        when(erasure.eraseBasedOn(WORKSPACE, ids, AdviceStaleCause.WITHDRAWAL)).thenReturn(3);
        when(rows.deleteResults(WORKSPACE, selected)).thenReturn(2);

        assertThat(eraser.erase(WORKSPACE, ids, AdviceStaleCause.WITHDRAWAL)).isEqualTo(5);

        var order = inOrder(context, reports, results, erasure, rows);
        order.verify(context).requireExcluded(WORKSPACE);
        order.verify(reports).eraseResultReferences(WORKSPACE, ids);
        order.verify(results).lockInIdOrder(WORKSPACE, selected);
        order.verify(erasure).eraseBasedOn(WORKSPACE, ids, AdviceStaleCause.WITHDRAWAL);
        order.verify(rows).deleteResults(WORKSPACE, selected);
    }

    @Test
    void shouldLeaveTheConversationFenceToTheCallerWhenRetentionErases() {
        var ids = List.of(UUID.randomUUID());

        eraser.erase(WORKSPACE, ids, AdviceStaleCause.RETENTION);

        verify(context, never()).requireExcluded(WORKSPACE);
        verify(erasure).eraseBasedOn(WORKSPACE, ids, AdviceStaleCause.RETENTION);
    }

    @Test
    void shouldTouchNothingWithoutResults() {
        assertThat(eraser.erase(WORKSPACE, List.of(), AdviceStaleCause.WITHDRAWAL))
                .isZero();

        verify(erasure, never()).eraseBasedOn(anyLong(), any(), any());
        verify(rows, never()).deleteResults(anyLong(), any());
    }
}

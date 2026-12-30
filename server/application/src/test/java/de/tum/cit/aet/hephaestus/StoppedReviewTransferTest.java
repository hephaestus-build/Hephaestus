package de.tum.cit.aet.hephaestus;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.inOrder;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import de.tum.cit.aet.hephaestus.reviews.runtime.StoppedReviewHistory;
import de.tum.cit.aet.hephaestus.work.evidence.pin.StoppedEvidenceImport;
import java.math.BigDecimal;
import java.sql.SQLException;
import java.util.List;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

@Tag("unit")
class StoppedReviewTransferTest {
    private final StoppedEvidenceImport evidence = mock(StoppedEvidenceImport.class);
    private final StoppedReviewHistory history = mock(StoppedReviewHistory.class);
    private final StoppedEvidenceImport.Report copies =
            new StoppedEvidenceImport.Report(5, 2, 1, 1, 0, 0, 0, 3, 1, 0, 0, 0, 0, "source");
    private final StoppedReviewHistory.Ledger receipts = ledger(0, "original");

    private static StoppedReviewHistory.Ledger ledger(long open, String digest) {
        return new StoppedReviewHistory.Ledger(1, 2, 1, 0, open, BigDecimal.ONE, BigDecimal.ZERO, digest);
    }

    private StoppedReviewHistory.Report report(long steps) {
        var details = new StoppedReviewHistory.Details(steps, 1, 0, 0, 0, 0, "details");
        return new StoppedReviewHistory.Report(5, 1, 1, 3, details, 0, 0, 0, receipts, "history");
    }

    private StoppedReviewTransfer.Inventory inspect() throws SQLException {
        when(history.inspectDetached()).thenReturn(receipts);
        when(history.inspectLedger(5)).thenReturn(receipts);
        when(evidence.inspect(5)).thenReturn(copies);
        return StoppedReviewTransfer.inspect(List.of(5L), evidence, history);
    }

    @Test
    void shouldRequireTheSameReceiptsAndVerifyTheArchiveBeforeSavingHistory() throws SQLException {
        var inventory = inspect();
        var report = report(3);
        when(evidence.transfer(5, copies)).thenReturn(copies);
        when(history.inspect(5)).thenReturn(report);
        StoppedReviewTransfer.transfer(inventory, evidence, history);

        var order = inOrder(evidence, history);
        order.verify(evidence).transfer(5, copies);
        order.verify(history).inspect(5);
        order.verify(history).transfer(5, report);
        order.verify(history).inspectDetached();
        when(history.inspectLedger(5)).thenReturn(ledger(0, "different"));
        assertThat(StoppedReviewTransfer.inspect(List.of(5L), evidence, history).digest())
                .isNotEqualTo(inventory.digest());
    }

    @Test
    void shouldRefuseOpenCallsWithoutAWorkspaceBeforeCopying() throws SQLException {
        when(history.inspectDetached()).thenReturn(ledger(1, "open"));
        assertThatThrownBy(() -> StoppedReviewTransfer.inspect(List.of(5L), evidence, history))
                .isInstanceOf(IllegalStateException.class);
        verifyNoInteractions(evidence);
    }

    @Test
    void shouldRefuseMissingStepsEvenWhenEachModuleAcceptsItsOwnCount() throws SQLException {
        var inventory = inspect();
        when(evidence.transfer(5, copies)).thenReturn(copies);
        when(history.inspect(5)).thenReturn(report(2));
        assertThatThrownBy(() -> StoppedReviewTransfer.transfer(inventory, evidence, history))
                .isInstanceOf(IllegalStateException.class);
        verify(history, never()).transfer(eq(5L), any());
    }
}

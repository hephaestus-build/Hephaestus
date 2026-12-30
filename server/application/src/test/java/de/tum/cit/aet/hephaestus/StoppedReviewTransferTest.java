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
import java.sql.Connection;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Statement;
import java.time.Duration;
import java.util.List;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.springframework.mock.env.MockEnvironment;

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

    private StoppedReviewHistory.Report report(long steps, String digest) {
        var details = new StoppedReviewHistory.Details(steps, 1, 0, 0, 0, 0, "details");
        return new StoppedReviewHistory.Report(5, 1, 1, 3, details, 0, 0, 0, receipts, digest);
    }

    private StoppedReviewTransfer.Inventory inspect(StoppedReviewHistory.Report report) throws SQLException {
        when(history.inspectDetached()).thenReturn(receipts);
        when(history.inspectOriginals(5)).thenReturn(report);
        when(evidence.inspect(5)).thenReturn(copies);
        return StoppedReviewTransfer.inspect(List.of(5L), evidence, history);
    }

    @Test
    void shouldRequireTheSameReceiptsAndVerifyTheArchiveBeforeSavingHistory() throws SQLException {
        var report = report(3, "history");
        var inventory = inspect(report);
        when(evidence.transfer(5, copies)).thenReturn(copies);
        StoppedReviewTransfer.transfer(inventory, evidence, history);

        var order = inOrder(evidence, history);
        order.verify(evidence).transfer(5, copies);
        order.verify(history).transfer(5, report);
        order.verify(history).inspectDetached();
        when(history.inspectOriginals(5)).thenReturn(report(3, "changed step status"));
        assertThat(StoppedReviewTransfer.inspect(List.of(5L), evidence, history).digest())
                .isNotEqualTo(inventory.digest());
    }

    @Test
    void shouldEndTheTransferredTextAfter30DaysAtMost() {
        var environment = new MockEnvironment().withProperty("hephaestus.agent.payload-retention", "P60D");
        assertThat(StoppedReviewTransfer.retention(environment)).isEqualTo(Duration.ofDays(30));
        environment.setProperty("hephaestus.agent.payload-retention", "P3D");
        assertThat(StoppedReviewTransfer.retention(environment)).isEqualTo(Duration.ofDays(3));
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
        var inventory = inspect(report(2, "history"));
        assertThatThrownBy(() -> StoppedReviewTransfer.transfer(inventory, evidence, history))
                .isInstanceOf(IllegalStateException.class);
        verify(evidence, never()).transfer(eq(5L), any());
        verify(history, never()).transfer(eq(5L), any());
    }

    @Test
    void shouldFailWhenTheCountedRowsChangedAndNoReceiptWasWritten() throws SQLException {
        var session = mock(Connection.class);
        var statement = mock(Statement.class);
        when(session.createStatement()).thenReturn(statement);
        when(statement.executeUpdate(any())).thenReturn(0);
        assertThatThrownBy(() -> StoppedReviewTransfer.record(session)).isInstanceOf(IllegalStateException.class);
    }

    @Test
    void shouldFindNothingToDoAfterTheOldTablesWereDropped() throws SQLException {
        var session = mock(Connection.class);
        var statement = mock(Statement.class);
        var rows = mock(ResultSet.class);
        when(session.createStatement()).thenReturn(statement);
        when(statement.executeQuery(any())).thenReturn(rows);
        when(rows.next()).thenReturn(true);
        when(rows.getBoolean(1)).thenReturn(true);
        var environment = new MockEnvironment().withProperty(StoppedReviewTransfer.PROPERTY, "inspect");
        new StoppedReviewTransfer().run(session, environment);
        verify(session).createStatement();
        verify(statement, never()).executeUpdate(any());
    }
}

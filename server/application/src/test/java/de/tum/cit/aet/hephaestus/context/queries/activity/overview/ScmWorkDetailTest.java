package de.tum.cit.aet.hephaestus.context.queries.activity.overview;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.inOrder;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import de.tum.cit.aet.hephaestus.accounts.identities.spi.IntegrationKind;
import de.tum.cit.aet.hephaestus.accounts.identities.spi.ProviderReference;
import de.tum.cit.aet.hephaestus.context.entities.items.integrations.scm.ReviewedDiff;
import de.tum.cit.aet.hephaestus.context.entities.items.scm.domain.item.ScmItemAccess;
import de.tum.cit.aet.hephaestus.context.entities.items.scm.domain.item.ScmItemEvents;
import de.tum.cit.aet.hephaestus.context.entities.items.scm.domain.item.ScmItemTransactions;
import de.tum.cit.aet.hephaestus.context.entities.items.scm.domain.item.ToolWorkRows;
import de.tum.cit.aet.hephaestus.context.entities.items.spi.ItemRef;
import de.tum.cit.aet.hephaestus.testconfig.BaseUnitTest;
import java.util.List;
import java.util.Optional;
import org.junit.jupiter.api.Test;

class ScmWorkDetailTest extends BaseUnitTest {
    private final ToolWorkRows rows = mock();
    private final ReviewedDiff diffs = mock();
    private final ScmItemTransactions transactions = mock();

    @Test
    void shouldReadTheMirrorBeforeItHoldsAConnection() {
        var item = new ItemRef(4, 41, ScmItemEvents.PULL_REQUEST, 9L);
        var reference = mock(ProviderReference.Visible.class);
        String head = "a".repeat(40);
        String base = "b".repeat(40);
        var row = mock(ToolWorkRows.Work.class);
        when(row.sha()).thenReturn(head);
        when(row.baseSha()).thenReturn(base);
        when(row.repositoryId()).thenReturn(51L);
        when(rows.tool()).thenReturn(IntegrationKind.GITHUB);
        when(rows.work(item.workspaceId(), ScmItemEvents.PULL_REQUEST, 61)).thenReturn(Optional.of(row));
        when(diffs.isEnabled()).thenReturn(true);
        when(transactions.snapshot(any())).thenReturn(Optional.empty());
        var selections = mock(ScmItemAccess.class);
        when(selections.selectedRow(item)).thenReturn(Optional.of(61L));
        var details = new ScmWorkDetail(
                mock(), selections, mock(), List.of(rows), mock(), mock(), diffs, transactions, mock(), mock());

        assertThat(details.read(item, 1, reference, head)).isEmpty();

        var order = inOrder(diffs, transactions);
        order.verify(diffs).current(item, 1, reference, 51, base, head);
        order.verify(transactions).snapshot(any());
        order.verifyNoMoreInteractions();
    }
}

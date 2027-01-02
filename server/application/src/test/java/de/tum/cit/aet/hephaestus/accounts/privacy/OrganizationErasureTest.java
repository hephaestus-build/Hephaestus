package de.tum.cit.aet.hephaestus.accounts.privacy;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import de.tum.cit.aet.hephaestus.platform.privacy.AccountErasure;
import de.tum.cit.aet.hephaestus.platform.privacy.spi.OrganizationErasureState;
import de.tum.cit.aet.hephaestus.platform.privacy.spi.OrganizationWorkspacePurge;
import de.tum.cit.aet.hephaestus.platform.privacy.spi.PrivacyJournal;
import de.tum.cit.aet.hephaestus.platform.privacy.spi.PrivacyJournalKind;
import de.tum.cit.aet.hephaestus.platform.privacy.spi.RestoredWorkspacePurges;
import de.tum.cit.aet.hephaestus.platform.privacy.spi.SlackDeliveries;
import de.tum.cit.aet.hephaestus.platform.tenancy.OrganizationContext;
import de.tum.cit.aet.hephaestus.testconfig.BaseUnitTest;
import de.tum.cit.aet.hephaestus.testconfig.PassThroughTransactionTemplate;
import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.Test;

class OrganizationErasureTest extends BaseUnitTest {
    private final OrganizationErasureState state = mock();
    private final OrganizationErasureRows rows = mock();
    private final OrganizationWorkspacePurge workspaces = mock();
    private final AccountErasure accounts = mock();
    private final RestoredWorkspacePurges restored = mock();
    private final SlackDeliveries deliveries = mock();
    private final PrivacyJournal journal = mock();
    private final PrivacyJournalShipping shipping = mock();
    private final OrganizationErasure erasure = new OrganizationErasure(
            state,
            rows,
            workspaces,
            accounts,
            restored,
            deliveries,
            () -> true,
            journal,
            shipping,
            new PassThroughTransactionTemplate(),
            new SimpleMeterRegistry());
    private final OrganizationContext customer = new OrganizationContext(2, "second.example.test", false);

    @Test
    void leavesTheFirstOrganizationAndPendingSendsAlone() {
        new OrganizationContext(1, "first.example.test", true).bind().run(erasure::run);
        verifyNoInteractions(state, rows, deliveries);
        when(state.due()).thenReturn(false, true);
        customer.bind().run(erasure::run);
        verifyNoInteractions(deliveries);
        when(deliveries.sendingInOrganization()).thenReturn(true);
        customer.bind().run(erasure::run);
        verifyNoInteractions(workspaces, accounts, journal);
    }

    @Test
    void resumesAtTheUnfinishedAccountAndWaitsForJournalCopies() {
        when(state.due()).thenReturn(true);
        when(workspaces.remaining()).thenReturn(List.of(23L)).thenReturn(List.of());
        when(workspaces.eraseForOrganization(23L)).thenReturn(true);
        when(rows.accounts())
                .thenReturn(List.of(31L, 32L))
                .thenReturn(List.of(32L))
                .thenReturn(List.of());
        doThrow(new IllegalStateException("interrupted"))
                .doNothing()
                .when(accounts)
                .eraseForAccount(32L);
        assertThatThrownBy(() -> customer.bind().run(erasure::run)).isInstanceOf(IllegalStateException.class);
        verifyNoInteractions(journal);
        var receipt = UUID.randomUUID();
        when(shipping.enabled()).thenReturn(true);
        when(rows.pendingShipments(true))
                .thenReturn(List.of(receipt))
                .thenReturn(List.of(receipt))
                .thenReturn(List.of());
        var subject = Map.<String, Object>of("organizationId", 2L);
        when(journal.confirmIfRecorded(null, PrivacyJournalKind.ORGANIZATION_ERASED, subject))
                .thenReturn(false, true);
        customer.bind().run(erasure::run);
        verify(workspaces).eraseForOrganization(23L);
        verify(accounts).eraseForAccount(31L);
        verify(accounts, times(2)).eraseForAccount(32L);
        verify(journal).confirmStored(receipt);
        verify(state, never()).finish();
        when(state.finish()).thenReturn(true);
        assertThat(customer.bind().call(() -> erasure.erase(false))).isTrue();
        verify(journal).record(PrivacyJournalKind.ORGANIZATION_ERASED, subject);
        verifyNoInteractions(restored);
    }

    @Test
    void aBackupUsesTheLocalPurgeAndNeverDisconnectsAtTheProvider() {
        when(state.due()).thenReturn(true);
        when(workspaces.remaining()).thenReturn(List.of(23L)).thenReturn(List.of());
        when(restored.purgeAgain(23L)).thenReturn(true);
        when(state.finish()).thenReturn(true);
        assertThat(customer.bind().call(() -> erasure.erase(true))).isTrue();
        verify(restored).purgeAgain(23L);
        verify(workspaces, never()).eraseForOrganization(23L);
    }
}

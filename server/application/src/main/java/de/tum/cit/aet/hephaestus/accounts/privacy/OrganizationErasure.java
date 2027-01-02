package de.tum.cit.aet.hephaestus.accounts.privacy;

import de.tum.cit.aet.hephaestus.platform.privacy.AccountErasure;
import de.tum.cit.aet.hephaestus.platform.privacy.spi.OrganizationErasureState;
import de.tum.cit.aet.hephaestus.platform.privacy.spi.OrganizationWorkspacePurge;
import de.tum.cit.aet.hephaestus.platform.privacy.spi.PrivacyJournal;
import de.tum.cit.aet.hephaestus.platform.privacy.spi.PrivacyJournalKind;
import de.tum.cit.aet.hephaestus.platform.privacy.spi.PurgedWorkspaceObjects;
import de.tum.cit.aet.hephaestus.platform.privacy.spi.RestoredWorkspacePurges;
import de.tum.cit.aet.hephaestus.platform.privacy.spi.SlackDeliveries;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import de.tum.cit.aet.hephaestus.platform.telemetry.metrics.CoreMetrics;
import de.tum.cit.aet.hephaestus.platform.tenancy.OrganizationJob;
import de.tum.cit.aet.hephaestus.platform.tenancy.OrganizationJobs;
import de.tum.cit.aet.hephaestus.platform.tenancy.WorkspaceAgnostic;
import io.micrometer.core.instrument.Gauge;
import io.micrometer.core.instrument.MeterRegistry;
import jakarta.annotation.PostConstruct;
import java.util.Map;
import java.util.Objects;
import lombok.RequiredArgsConstructor;
import net.javacrumbs.shedlock.spring.annotation.SchedulerLock;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Service;
import org.springframework.transaction.support.TransactionTemplate;

/** Only completed purges disappear from the next pass. Provider and bucket calls run between transactions. */
@Service
@ConditionalOnServerRole
@RequiredArgsConstructor
@WorkspaceAgnostic("Each pass purges the workspaces and accounts of one due organization")
class OrganizationErasure {
    private final OrganizationErasureState state;
    private final OrganizationErasureRows rows;
    private final OrganizationWorkspacePurge workspaces;
    private final AccountErasure accounts;
    private final RestoredWorkspacePurges restored;
    private final SlackDeliveries deliveries;
    private final PurgedWorkspaceObjects objects;
    private final PrivacyJournal journal;
    private final PrivacyJournalShipping shipping;
    private final TransactionTemplate transactions;

    private final MeterRegistry meters;

    @PostConstruct
    void register() {
        Gauge.builder(
                        CoreMetrics.ORGANIZATION_ERASURE_OVERDUE_SECONDS,
                        state,
                        OrganizationErasureState::oldestOverdueSeconds)
                .description("Seconds since the oldest organization erasure was due")
                .register(meters);
    }

    @OrganizationJob(OrganizationJob.Scope.INCLUDING_SUSPENDED)
    @Scheduled(fixedDelayString = "PT5M")
    @SchedulerLock(name = "organizationErasure", lockAtMostFor = "PT30M", lockAtLeastFor = "PT30S")
    public void run() {
        erase(false);
    }

    /** The restored database can contain the receipt and still have rows from before the final delete. */
    void restore() {
        if (OrganizationJobs.requireCurrent().first())
            throw new IllegalStateException("Cannot erase the first organization");
        transactions.executeWithoutResult(status -> state.markRestored());
        if (!erase(true)) throw new IllegalStateException("Organization erasure has not completed");
    }

    boolean erase(boolean recovery) {
        var organization = OrganizationJobs.requireCurrent();
        if (organization.first()) return false;
        var ids = transactions.execute(
                status -> state.due() && !deliveries.sendingInOrganization() ? workspaces.remaining() : null);
        if (ids == null) return false;
        for (long workspace : ids) {
            boolean done = OrganizationJobs.workspace(workspace)
                    .call(() -> recovery ? restored.purgeAgain(workspace) : workspaces.eraseForOrganization(workspace));
            if (!done) return false;
        }
        for (long account : Objects.requireNonNull(transactions.execute(status -> rows.accounts()))) {
            accounts.eraseForAccount(account);
        }
        if (!objects.removeRetired()) return false;
        var ready = transactions.execute(status -> {
            if (!state.due()
                    || !workspaces.remaining().isEmpty()
                    || !rows.accounts().isEmpty()) return false;
            var subject = Map.<String, Object>of("organizationId", organization.id());
            if (!journal.confirmIfRecorded(null, PrivacyJournalKind.ORGANIZATION_ERASED, subject)) {
                journal.record(PrivacyJournalKind.ORGANIZATION_ERASED, subject);
            }
            return true;
        });
        if (!Boolean.TRUE.equals(ready)) return false;
        var pending = Objects.requireNonNull(transactions.execute(status -> rows.pendingShipments(shipping.enabled())));
        for (var entry : pending) journal.confirmStored(entry);
        return Boolean.TRUE.equals(transactions.execute(status -> state.due()
                && !deliveries.sendingInOrganization()
                && rows.pendingShipments(shipping.enabled()).isEmpty()
                && state.finish()));
    }
}

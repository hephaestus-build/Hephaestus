package de.tum.cit.aet.hephaestus.operations.productfeedback.adapter;

import de.tum.cit.aet.hephaestus.accounts.account.spi.AccountAbsorptionContributor;
import de.tum.cit.aet.hephaestus.ai.usage.contract.ReportDraftCleanup;
import de.tum.cit.aet.hephaestus.ai.usage.productfeedback.drafting.ProductFeedbackDrafts;
import de.tum.cit.aet.hephaestus.operations.productfeedback.IssueErasure;
import de.tum.cit.aet.hephaestus.operations.productfeedback.ProductFeedbackConsentRepository;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import org.springframework.core.annotation.Order;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

/**
 * Draft admission, completion and issue writes lock the filing first. Issue erasure takes those locks for an account
 * or workspace. The account or workspace lock prevents a new submission between the two queries.
 * Lock the reports separately because a report can have no filing.
 */
@Component
@ConditionalOnServerRole
@Order(26) // Take the filings before Delivery moves the actions of the unclaimed account (35).
@RequiredArgsConstructor
@Transactional(propagation = Propagation.MANDATORY)
public class ReportDeletion implements AccountAbsorptionContributor {
    private final IssueErasure issues;
    private final ReportDraftCleanup drafts;
    private final Optional<ProductFeedbackDrafts.Queue> draftRuns;
    private final ReportDeletionRepository rows;
    private final ProductFeedbackConsentRepository consents;

    @Override
    public void absorb(long claimedAccountId, long unclaimedAccountId) {
        ofAccount(unclaimedAccountId);
    }

    @Transactional
    public void eraseAccount(long accountId) {
        ofAccount(accountId);
        consents.deleteAllByAccountId(accountId);
    }

    private void ofAccount(long accountId) {
        issues.ofAccount(accountId);
        deleteLocked(rows.lockAccount(accountId));
    }

    public void ofWorkspace(long workspaceId) {
        issues.ofWorkspace(workspaceId);
        deleteLocked(rows.lockWorkspace(workspaceId));
    }

    /** A replay can still find filings in the restored database. */
    public int selected(List<UUID> ids) {
        return ids.isEmpty() ? 0 : deleteLocked(rows.lockSelected(ids));
    }

    private int deleteLocked(List<UUID> reports) {
        if (reports.isEmpty()) return 0;
        draftRuns.ifPresent(queue -> rows.waiting(reports).forEach(queue::erase));
        drafts.forgetDrafts(reports);
        return rows.deleteLocked(reports);
    }
}

package de.tum.cit.aet.hephaestus.operations.productfeedback;

import de.tum.cit.aet.hephaestus.accounts.privacy.spi.Removals;
import de.tum.cit.aet.hephaestus.organizations.workspaces.spi.WorkspaceLocks;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import java.time.Instant;
import java.util.List;
import lombok.RequiredArgsConstructor;
import org.jspecify.annotations.Nullable;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Component;
import org.springframework.web.server.ResponseStatusException;

/** A person's choices whether their reports can become public issues. Each choice is a new row. */
@Component
@ConditionalOnServerRole
@RequiredArgsConstructor
class SharingChoices {
    private final ProductFeedbackConsentRepository consents;
    private final DestinationSettings destinations;
    private final ProductFeedbackRepository feedback;
    private final WorkspaceLocks workspaceLocks;
    private final Removals removals;

    /** The newest choice for the current notice version; an older notice's choice does not count. */
    @Nullable
    ProductFeedbackConsent current(long accountId) {
        int notice = destinations.current().getNoticeVersion();
        return consents.findFirstByAccountIdOrderByCreatedAtDesc(accountId)
                .filter(consent -> consent.getNoticeVersion() == notice)
                .orElse(null);
    }

    /**
     * Holds the workspaces of the person's reports and then the account alone, so the caller can lock the filings after
     * them. A workspace purge holds its workspace first, then deletes the filings, and updates the accounts last.
     *
     * @return false when a report came from one more workspace before this held the account. Start again then, in a new
     *     transaction: a workspace is held before the account.
     */
    boolean holdWithReports(long accountId) {
        List<Long> workspaces = feedback.findWorkspacesOfReports(accountId);
        workspaceLocks.holdForErasure(workspaces);
        holdAccount(accountId, Removals.AccountWrite.RECORD_UPDATE);
        // No report comes any more: a new one shares the account.
        return workspaces.containsAll(feedback.findWorkspacesOfReports(accountId));
    }

    private void holdAccount(long accountId, Removals.AccountWrite kind) {
        if (!removals.holdForAccount(accountId, kind))
            throw new ResponseStatusException(HttpStatus.FORBIDDEN, "Your account cannot change this choice now.");
    }

    /** Stores a new choice of an active account. */
    void change(long accountId, boolean allowPublic, boolean mention, Instant now) {
        holdAccount(accountId, Removals.AccountWrite.RECORD);
        int notice = destinations.current().getNoticeVersion();
        consents.save(new ProductFeedbackConsent(accountId, allowPublic, mention, notice, now));
    }

    /**
     * The consent behind a tick: the current one if it already allows a public issue, otherwise a new event. The caller
     * holds the account, or a filing of the account. An erasure waits for both before it deletes the choices.
     */
    ProductFeedbackConsent ticked(
            long accountId,
            @Nullable ProductFeedbackConsent current,
            ProductFeedbackDestination destination,
            Instant now) {
        if (current != null && current.isAllowPublic()) return current;
        return consents.save(new ProductFeedbackConsent(
                accountId, true, current != null && current.isMention(), destination.getNoticeVersion(), now));
    }
}

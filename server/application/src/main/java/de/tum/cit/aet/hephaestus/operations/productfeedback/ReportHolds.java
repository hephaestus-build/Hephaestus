package de.tum.cit.aet.hephaestus.operations.productfeedback;

import de.tum.cit.aet.hephaestus.accounts.account.spi.AccountIssuanceHolds;
import de.tum.cit.aet.hephaestus.organizations.workspaces.spi.WorkspaceLocks;
import de.tum.cit.aet.hephaestus.platform.privacy.spi.Removals;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import de.tum.cit.aet.hephaestus.platform.web.errors.AccessForbiddenException;
import de.tum.cit.aet.hephaestus.platform.web.errors.EntityNotFoundException;
import java.util.List;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import org.jspecify.annotations.Nullable;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Component;
import org.springframework.web.server.ResponseStatusException;

/**
 * Holds the person who sends, resolves or reopens a report, or changes the destinations, until the transaction ends.
 * Call it before any other lock: the workspace of the report comes first, if there is one, and then the account. A
 * workspace purge holds its workspace first, then deletes the filings, and updates the accounts of the members last.
 */
@Component
@ConditionalOnServerRole
@RequiredArgsConstructor
class ReportHolds {
    private final ProductFeedbackRepository feedback;
    private final WorkspaceLocks workspaceLocks;
    private final AccountIssuanceHolds accounts;
    private final Removals removals;

    /** A new report needs an active account. A report from a workspace also needs that workspace active. */
    void holdSender(long accountId, @Nullable Long workspaceId) {
        if (workspaceId != null && !workspaceLocks.holdActive(workspaceId))
            throw new EntityNotFoundException("Workspace", workspaceId);
        if (!removals.holdForAccount(accountId, Removals.AccountWrite.RECORD))
            throw new ResponseStatusException(HttpStatus.FORBIDDEN, "Your account cannot send a report now.");
    }

    /** An admin needs an active account to resolve or reopen a report. The workspace of the report can be inactive. */
    void holdAdminOf(UUID report, long accountId) {
        workspaceLocks.holdForErasure(
                feedback.findWorkspaceOfReport(report).map(List::of).orElse(List.of()));
        holdAdmin(accountId);
    }

    /** An admin needs an active account to change the destinations. */
    void holdAdmin(long accountId) {
        if (!accounts.holdActiveAccount(accountId))
            throw new AccessForbiddenException("Your account is not active. You cannot make this change.");
    }
}

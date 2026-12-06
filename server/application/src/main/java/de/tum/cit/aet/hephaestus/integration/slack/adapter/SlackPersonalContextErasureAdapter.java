package de.tum.cit.aet.hephaestus.integration.slack.adapter;

import de.tum.cit.aet.hephaestus.core.auth.spi.AccountErasureContributor;
import de.tum.cit.aet.hephaestus.core.auth.spi.AccountPersonalContextExport;
import de.tum.cit.aet.hephaestus.core.privacy.spi.ErasesColumns;
import de.tum.cit.aet.hephaestus.core.runtime.ConditionalOnServerRole;
import de.tum.cit.aet.hephaestus.integration.slack.domain.SlackPersonalContextGrantRepository;
import de.tum.cit.aet.hephaestus.workspace.spi.WorkspaceSummaryQuery;
import java.util.List;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

/** Erases a person's grants with their account, and puts them in the account's own export. */
@Component
@ConditionalOnServerRole
@RequiredArgsConstructor
@ErasesColumns({"slack_personal_context_grant.account_id", "slack_personal_context_grant.slack_user_id"})
class SlackPersonalContextErasureAdapter implements AccountErasureContributor, AccountPersonalContextExport {
    private final SlackPersonalContextGrantRepository grants;
    private final WorkspaceSummaryQuery workspaces;

    @Override
    @Transactional
    public void eraseAccount(long accountId) {
        var _ = grants.deleteByAccountId(accountId);
    }

    @Override
    @Transactional(readOnly = true)
    public List<Grant> grants(long accountId) {
        return grants.findByAccountId(accountId).stream()
                .map(grant -> new Grant(
                        workspaces
                                .findById(grant.getWorkspaceId())
                                .map(WorkspaceSummaryQuery.WorkspaceSummary::displayName)
                                .orElse(null),
                        grant.getTeamId(),
                        grant.getSlackUserId(),
                        grant.getTermsVersion(),
                        grant.getGrantedAt(),
                        grant.getRevokedAt()))
                .toList();
    }
}

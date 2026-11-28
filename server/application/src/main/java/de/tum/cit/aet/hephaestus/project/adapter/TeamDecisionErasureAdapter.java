package de.tum.cit.aet.hephaestus.project.adapter;

import de.tum.cit.aet.hephaestus.core.auth.spi.AccountErasureContributor;
import de.tum.cit.aet.hephaestus.core.runtime.ConditionalOnServerRole;
import de.tum.cit.aet.hephaestus.project.TeamDecisionRepository;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

/**
 * Account erasure keeps the team decisions the account recorded and drops its name. An erasure keeps the account as a
 * tombstone, so the SET NULL on the author's key never fires. A workspace purge needs nothing here: the database
 * deletes decisions with their project team.
 */
@Component
@ConditionalOnServerRole
@RequiredArgsConstructor
class TeamDecisionErasureAdapter implements AccountErasureContributor {
    private final TeamDecisionRepository decisions;

    @Override
    @Transactional
    public void eraseAccount(long accountId) {
        decisions.eraseAuthor(accountId);
    }
}

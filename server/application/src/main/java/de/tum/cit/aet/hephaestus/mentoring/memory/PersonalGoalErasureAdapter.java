package de.tum.cit.aet.hephaestus.mentoring.memory;

import de.tum.cit.aet.hephaestus.accounts.privacy.spi.ErasesColumns;
import de.tum.cit.aet.hephaestus.accounts.privacy.spi.OwnerScope;
import de.tum.cit.aet.hephaestus.mentoring.export.MentorAccountErasure;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import lombok.RequiredArgsConstructor;
import org.springframework.core.annotation.Order;
import org.springframework.stereotype.Component;

/** Erases the goal with the account without adding it to the staff preview or erasure receipts. */
@Component
@ConditionalOnServerRole
@RequiredArgsConstructor
@OwnerScope.StoredOwnerOperation
@ErasesColumns("personal_goal.account_id")
// The account step clears goals before personal context grants.
@Order(2)
public class PersonalGoalErasureAdapter implements MentorAccountErasure {
    private final OwnerScope owners;
    private final PersonalGoals goals;

    @Override
    public void eraseAccount(long accountId) {
        owners.ofJob(accountId);
        goals.erase(accountId);
    }
}

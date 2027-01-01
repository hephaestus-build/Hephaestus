package de.tum.cit.aet.hephaestus.organizations.membership.onboarding;

import de.tum.cit.aet.hephaestus.accounts.identities.people.People;
import de.tum.cit.aet.hephaestus.organizations.workspaces.spi.MemberAiPreferences;
import de.tum.cit.aet.hephaestus.platform.web.errors.EntityNotFoundException;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * Account choices apply to actual developers, including unclaimed roster accounts. Explicit nobody
 * assignments have no person choice; every copied person's consent remains a capture requirement.
 */
@Service
@RequiredArgsConstructor
class MemberAiPreferencesAdapter implements MemberAiPreferences {
    private final People choices;

    @Override
    @Transactional(readOnly = true)
    public Decision forDeveloper(long developerId) {
        var account = choices.find(developerId).orElseThrow(() -> new EntityNotFoundException("Account", developerId));
        return new Decision(account.aiChoice());
    }
}

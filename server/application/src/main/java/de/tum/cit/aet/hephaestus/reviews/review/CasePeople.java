package de.tum.cit.aet.hephaestus.reviews.review;

import de.tum.cit.aet.hephaestus.accounts.privacy.spi.PersonAiChoices;
import de.tum.cit.aet.hephaestus.accounts.privacy.spi.Removals;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import de.tum.cit.aet.hephaestus.reviews.adapter.EvidenceReceipts;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;

/** What the people whose data a saved case holds allow now. */
@Component
@ConditionalOnServerRole
@RequiredArgsConstructor
class CasePeople {
    private final EvidenceReceipts receipts;
    private final PersonAiChoices choices;
    private final Removals removals;

    /** Whether one of them was removed, or wrote part of the work and chose No AI. */
    boolean anyRefuses(CaseAccess.Dependencies deps) {
        return receipts.isSuppressed(deps.identities())
                || choices.anyRefusesAi(deps.writers())
                || deps.roles().stream().anyMatch(i -> removals.isRemoved(i.providerId(), i.subject(), i.teamId()));
    }
}

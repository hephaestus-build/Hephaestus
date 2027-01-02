package de.tum.cit.aet.hephaestus.ai.budgets.config;

import de.tum.cit.aet.hephaestus.accounts.account.domain.AiChoice;
import de.tum.cit.aet.hephaestus.accounts.account.spi.PersonalAiScope;
import de.tum.cit.aet.hephaestus.ai.models.config.PersonalAiReadinessDTO;
import de.tum.cit.aet.hephaestus.ai.models.run.personal.PersonalReadiness;
import de.tum.cit.aet.hephaestus.platform.privacy.spi.Removals;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import de.tum.cit.aet.hephaestus.platform.web.errors.MentoringProblems;
import lombok.RequiredArgsConstructor;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.ErrorResponseException;

/**
 * A person's confirmation of their personal AI scope, in one transaction: the account's person-data write fence, then
 * the account row. The fence refuses an account that is not active or whose data a processing restriction stops, so
 * every refusal writes nothing.
 */
@Service
@ConditionalOnServerRole
@RequiredArgsConstructor
class PersonalAiScopeConfirmation {

    private final Removals removals;
    private final PersonalAiScope scope;
    private final PersonalModelAdmissionAdapter admission;

    @Transactional
    public PersonalAiReadinessDTO confirm(long accountId, AiChoice shown) {
        return PersonalAiReadinessDTO.from(confirmReadiness(accountId, shown));
    }

    private PersonalReadiness confirmReadiness(long accountId, AiChoice shown) {
        if (!removals.holdForAccount(accountId, Removals.AccountWrite.RECORD_UPDATE))
            return PersonalReadiness.PERSON_UNAVAILABLE;
        if (!scope.confirmAiPersonalScope(accountId, shown)) {
            throw new ErrorResponseException(
                    HttpStatus.CONFLICT, MentoringProblems.changedSinceShown("ai-choice"), null);
        }
        return admission.statusWithFenceHeld(accountId);
    }
}

package de.tum.cit.aet.hephaestus.aimodels.config;

import de.tum.cit.aet.hephaestus.accounts.auth.domain.AiChoice;
import de.tum.cit.aet.hephaestus.accounts.auth.spi.PersonalAiScope;
import de.tum.cit.aet.hephaestus.accounts.privacy.spi.PersonDataWriteFence;
import de.tum.cit.aet.hephaestus.agentruns.run.personal.PersonalReadiness;
import de.tum.cit.aet.hephaestus.platform.errors.MentoringProblems;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import lombok.RequiredArgsConstructor;
import org.jspecify.annotations.Nullable;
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

    private final PersonDataWriteFence fence;
    private final PersonalAiScope scope;
    private final PersonalModelAdmissionAdapter admission;

    @Transactional
    public PersonalAiReadinessDTO confirm(long accountId, AiChoice shown, @Nullable Integer shownVersion) {
        return PersonalAiReadinessDTO.from(confirmReadiness(accountId, shown, shownVersion));
    }

    private PersonalReadiness confirmReadiness(long accountId, AiChoice shown, @Nullable Integer shownVersion) {
        if (!fence.holdForAccountRecordUpdate(accountId)) return PersonalReadiness.PERSON_UNAVAILABLE;
        if (!scope.confirmAiPersonalScope(accountId, shown, shownVersion)) {
            throw new ErrorResponseException(
                    HttpStatus.CONFLICT, MentoringProblems.changedSinceShown("ai-choice"), null);
        }
        return admission.statusWithFenceHeld(accountId);
    }
}

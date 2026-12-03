package de.tum.cit.aet.hephaestus.agent.config;

import de.tum.cit.aet.hephaestus.core.auth.domain.AiChoice;
import de.tum.cit.aet.hephaestus.core.auth.spi.PersonalAiScope;
import de.tum.cit.aet.hephaestus.core.privacy.spi.PersonDataWriteFence;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * A person's confirmation of their personal AI scope, in one transaction: the account's person-data write fence, then
 * the account row. The fence refuses an account that is not active or whose data a processing restriction stops, so
 * every refusal writes nothing.
 */
@Service
@RequiredArgsConstructor
class PersonalAiScopeConfirmation {

    enum Outcome {
        CONFIRMED,
        /** The account's AI choice is no longer the one the person saw. */
        CHOICE_CHANGED,
        /** The account is not active, or a processing restriction stops its data. */
        UNAVAILABLE
    }

    private final PersonDataWriteFence fence;
    private final PersonalAiScope scope;

    @Transactional
    public Outcome confirm(long accountId, AiChoice shown) {
        if (!fence.holdForAccountRecordWrite(accountId)) return Outcome.UNAVAILABLE;
        return scope.confirmAiPersonalScope(accountId, shown) ? Outcome.CONFIRMED : Outcome.CHOICE_CHANGED;
    }
}

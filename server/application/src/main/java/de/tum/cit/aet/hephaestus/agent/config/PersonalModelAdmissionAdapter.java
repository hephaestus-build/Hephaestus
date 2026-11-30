package de.tum.cit.aet.hephaestus.agent.config;

import de.tum.cit.aet.hephaestus.agent.catalog.InstanceLlmSettings;
import de.tum.cit.aet.hephaestus.agent.catalog.InstanceLlmSettingsService;
import de.tum.cit.aet.hephaestus.agent.catalog.LlmModel;
import de.tum.cit.aet.hephaestus.agent.catalog.LlmModelPrice;
import de.tum.cit.aet.hephaestus.agent.catalog.LlmModelPriceRepository;
import de.tum.cit.aet.hephaestus.core.auth.spi.CommittedConsentQuery;
import de.tum.cit.aet.hephaestus.core.privacy.spi.PersonDataWriteFence;
import de.tum.cit.aet.hephaestus.mentor.spi.PersonalAdmission;
import de.tum.cit.aet.hephaestus.mentor.spi.PersonalModelAdmission;
import de.tum.cit.aet.hephaestus.mentor.spi.PersonalReadiness;
import de.tum.cit.aet.hephaestus.mentor.spi.PersonalResultAuthority;
import de.tum.cit.aet.hephaestus.mentor.spi.PersonalRoute;
import java.util.List;
import java.util.Map;
import java.util.function.Function;
import java.util.stream.Collectors;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

/**
 * Admits personal conversations to the instance's personal model. Each decision first holds the account's person-data
 * write fence, which also takes the account row {@code FOR SHARE} and refuses an inactive or processing-restricted
 * account, so a consent change commits either before the decision or after its transaction.
 */
@Service
@RequiredArgsConstructor
class PersonalModelAdmissionAdapter implements PersonalModelAdmission {

    private final PersonDataWriteFence fence;
    private final CommittedConsentQuery consents;
    private final InstanceLlmSettingsService settings;
    private final PersonalModelAssignmentRepository assignments;
    private final LlmModelPriceRepository prices;

    /** The same decision as {@link #admit}, so the status view never offers what admission refuses. */
    @Override
    @Transactional
    public PersonalReadiness status(long accountId) {
        return switch (decide(accountId)) {
            case PersonalAdmission.Admitted _ -> PersonalReadiness.READY;
            case PersonalAdmission.Refused refused -> refused.reason();
        };
    }

    @Override
    @Transactional(propagation = Propagation.MANDATORY)
    public PersonalAdmission admit(long accountId) {
        return decide(accountId);
    }

    @Override
    @Transactional(propagation = Propagation.MANDATORY)
    public PersonalResultAuthority authorizeResult(PersonalRoute route) {
        if (!fence.holdForAccountRecordWrite(route.accountId())) return PersonalResultAuthority.CONSENT_CHANGED;
        return PersonalAdmissionPolicy.authorizeResult(
                consents.committedConsent(route.accountId()).orElse(null), route.tier());
    }

    private PersonalAdmission decide(long accountId) {
        if (!fence.holdForAccountRecordWrite(accountId)) {
            return new PersonalAdmission.Refused(PersonalReadiness.PERSON_UNAVAILABLE);
        }
        InstanceLlmSettings instance = settings.get();
        return PersonalAdmissionPolicy.admit(
                accountId,
                consents.committedConsent(accountId).orElse(null),
                instance.getPersonalMonthlyBudgetUsd(),
                instance.getPersonalAccountMonthlyBudgetUsd(),
                slots());
    }

    private List<PersonalAdmissionPolicy.Slot> slots() {
        List<PersonalModelAssignment> assigned = assignments.findAllWithModel();
        Map<Long, LlmModelPrice> current = prices
                .findByModelIdInAndEffectiveToIsNull(
                        assigned.stream().map(slot -> slot.getModel().getId()).toList())
                .stream()
                .collect(Collectors.toMap(price -> price.getModel().getId(), Function.identity()));
        return assigned.stream()
                .map(slot -> {
                    LlmModel model = slot.getModel();
                    LlmModelPrice price = current.get(model.getId());
                    return new PersonalAdmissionPolicy.Slot(
                            slot.getTier(),
                            model.getId(),
                            model.getConnection().getId(),
                            model.getDataHandlingTier(),
                            model.isEnabled() && model.getConnection().isEnabled(),
                            price == null ? null : price.getId(),
                            PersonalAdmissionPolicy.billsEveryRate(price),
                            model.limits());
                })
                .toList();
    }
}

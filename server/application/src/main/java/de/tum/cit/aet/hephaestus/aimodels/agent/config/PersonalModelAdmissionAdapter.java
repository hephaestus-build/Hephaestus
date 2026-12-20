package de.tum.cit.aet.hephaestus.aimodels.agent.config;

import de.tum.cit.aet.hephaestus.accounts.core.auth.spi.CommittedConsentQuery;
import de.tum.cit.aet.hephaestus.agentruns.metrics.AgentMetrics;
import de.tum.cit.aet.hephaestus.agentruns.run.personal.PersonalAdmission;
import de.tum.cit.aet.hephaestus.agentruns.run.personal.PersonalAttemptCredential;
import de.tum.cit.aet.hephaestus.agentruns.run.personal.PersonalGrant;
import de.tum.cit.aet.hephaestus.agentruns.run.personal.PersonalModelAdmission;
import de.tum.cit.aet.hephaestus.agentruns.run.personal.PersonalReadiness;
import de.tum.cit.aet.hephaestus.agentruns.run.personal.PersonalResultAuthority;
import de.tum.cit.aet.hephaestus.agentruns.run.personal.PersonalRoute;
import de.tum.cit.aet.hephaestus.aimodels.agent.catalog.InstanceLlmSettings;
import de.tum.cit.aet.hephaestus.aimodels.agent.catalog.InstanceLlmSettingsService;
import de.tum.cit.aet.hephaestus.aimodels.agent.catalog.LlmModel;
import de.tum.cit.aet.hephaestus.aimodels.agent.catalog.LlmModelPrice;
import de.tum.cit.aet.hephaestus.aimodels.agent.catalog.LlmModelPriceRepository;
import de.tum.cit.aet.hephaestus.core.privacy.spi.PersonDataWriteFence;
import io.micrometer.core.instrument.Counter;
import io.micrometer.core.instrument.MeterRegistry;
import java.math.BigDecimal;
import java.util.EnumMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;
import java.util.function.Function;
import java.util.stream.Collectors;
import org.jspecify.annotations.Nullable;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

/**
 * Admits personal conversations to the instance's personal model. Each decision first holds the account's person-data
 * write fence, which also takes the account row {@code FOR SHARE} and refuses an inactive or processing-restricted
 * account, so a consent change commits either before the decision or after its transaction.
 */
@Service
class PersonalModelAdmissionAdapter implements PersonalModelAdmission {

    private final PersonDataWriteFence fence;
    private final CommittedConsentQuery consents;
    private final InstanceLlmSettingsService settings;
    private final PersonalModelAssignmentRepository assignments;
    private final LlmModelPriceRepository prices;
    private final PersonalDispatchGrant grants;
    /** One series for each result, registered at start, so an alert reads a rate from zero. */
    private final Counter granted;

    private final Map<PersonalGrant.Reason, Counter> refusals = new EnumMap<>(PersonalGrant.Reason.class);

    PersonalModelAdmissionAdapter(
            PersonDataWriteFence fence,
            CommittedConsentQuery consents,
            InstanceLlmSettingsService settings,
            PersonalModelAssignmentRepository assignments,
            LlmModelPriceRepository prices,
            PersonalDispatchGrant grants,
            MeterRegistry meters) {
        this.fence = fence;
        this.consents = consents;
        this.settings = settings;
        this.assignments = assignments;
        this.prices = prices;
        this.grants = grants;
        this.granted = meters.counter(AgentMetrics.LLM_PERSONAL_GRANTS, "result", "granted");
        for (PersonalGrant.Reason reason : PersonalGrant.Reason.values())
            refusals.put(
                    reason,
                    meters.counter(
                            AgentMetrics.LLM_PERSONAL_GRANTS,
                            "result",
                            reason.name().toLowerCase(Locale.ROOT)));
    }

    /** The same decision as {@link #admit}, so the status view never offers what admission refuses. */
    @Override
    @Transactional
    public PersonalReadiness status(long accountId) {
        if (!fence.holdForAccountRecordWrite(accountId)) return PersonalReadiness.PERSON_UNAVAILABLE;
        return statusWithFenceHeld(accountId);
    }

    @Override
    @Transactional(propagation = Propagation.MANDATORY)
    public PersonalAdmission admit(long accountId) {
        if (!fence.holdForAccountRecordWrite(accountId)) {
            return new PersonalAdmission.Refused(PersonalReadiness.PERSON_UNAVAILABLE);
        }
        return decideWithFenceHeld(accountId);
    }

    /** Counted after the grant's transaction commits, so a rolled-back grant counts nothing. */
    @Override
    @Transactional(propagation = Propagation.NEVER)
    public PersonalGrant grant(
            PersonalAttemptCredential credential, @Nullable BigDecimal boundUsd, @Nullable UUID reuseCallId) {
        PersonalGrant result = grants.grant(credential, boundUsd, reuseCallId);
        switch (result) {
            case PersonalGrant.Granted _ -> granted.increment();
            case PersonalGrant.Refused refusal ->
                Objects.requireNonNull(refusals.get(refusal.reason())).increment();
        }
        return result;
    }

    @Override
    @Transactional(propagation = Propagation.MANDATORY)
    public PersonalResultAuthority authorizeResult(PersonalRoute route) {
        if (!fence.holdForAccountRecordWrite(route.accountId())) return PersonalResultAuthority.CONSENT_CHANGED;
        return PersonalAdmissionPolicy.authorizeResult(
                consents.committedConsent(route.accountId()).orElse(null), route.tier());
    }

    /**
     * The caller already holds the fence. Scanning identities again with the account row held could wait on
     * erasure of a newly linked identity while that erasure waits for the account row.
     */
    PersonalReadiness statusWithFenceHeld(long accountId) {
        return switch (decideWithFenceHeld(accountId)) {
            case PersonalAdmission.Admitted _ -> PersonalReadiness.READY;
            case PersonalAdmission.Refused refused -> refused.reason();
        };
    }

    private PersonalAdmission decideWithFenceHeld(long accountId) {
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

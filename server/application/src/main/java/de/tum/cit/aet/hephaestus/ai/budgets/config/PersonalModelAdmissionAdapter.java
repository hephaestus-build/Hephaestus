package de.tum.cit.aet.hephaestus.ai.budgets.config;

import de.tum.cit.aet.hephaestus.accounts.account.spi.CommittedConsentQuery;
import de.tum.cit.aet.hephaestus.ai.budgets.LlmBudget;
import de.tum.cit.aet.hephaestus.ai.budgets.LlmBudgetRepository;
import de.tum.cit.aet.hephaestus.ai.budgets.LlmBudgetService.MonthWindow;
import de.tum.cit.aet.hephaestus.ai.models.InstanceLlmSettingsRepository.PersonalCaps;
import de.tum.cit.aet.hephaestus.ai.models.InstanceLlmSettingsService;
import de.tum.cit.aet.hephaestus.ai.models.LlmModelPrice;
import de.tum.cit.aet.hephaestus.ai.models.LlmModelPriceRepository;
import de.tum.cit.aet.hephaestus.ai.models.config.PersonalModelAssignment;
import de.tum.cit.aet.hephaestus.ai.models.config.PersonalModelAssignmentRepository;
import de.tum.cit.aet.hephaestus.ai.models.config.PersonalModelSlot;
import de.tum.cit.aet.hephaestus.ai.models.run.model.RunModelCalls;
import de.tum.cit.aet.hephaestus.ai.models.run.personal.PersonalAdmission;
import de.tum.cit.aet.hephaestus.ai.models.run.personal.PersonalAttemptCredential;
import de.tum.cit.aet.hephaestus.ai.models.run.personal.PersonalGrant;
import de.tum.cit.aet.hephaestus.ai.models.run.personal.PersonalModelAdmission;
import de.tum.cit.aet.hephaestus.ai.models.run.personal.PersonalReadiness;
import de.tum.cit.aet.hephaestus.ai.models.run.personal.PersonalResultAuthority;
import de.tum.cit.aet.hephaestus.ai.models.run.personal.PersonalRoute;
import de.tum.cit.aet.hephaestus.ai.usage.LlmUsageEventRepository;
import de.tum.cit.aet.hephaestus.ai.usage.metrics.AgentMetrics;
import de.tum.cit.aet.hephaestus.platform.privacy.spi.Removals;
import io.micrometer.core.instrument.Counter;
import io.micrometer.core.instrument.MeterRegistry;
import java.math.BigDecimal;
import java.time.YearMonth;
import java.time.ZoneOffset;
import java.util.EnumMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;
import java.util.function.Function;
import java.util.stream.Collectors;
import org.jspecify.annotations.Nullable;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

/**
 * Admits personal conversations to the instance's personal model. Each decision first holds the account's person-data
 * write fence, which also takes the account row {@code FOR SHARE} and refuses an inactive or processing-restricted
 * account, so a consent change commits either before the decision or after its transaction. A server that cannot make
 * the call ({@link RunModelCalls}, the agent runtime's) has no personal model set up, so its status view and its
 * admission agree with what the call can do.
 */
@Service
class PersonalModelAdmissionAdapter implements PersonalModelAdmission {

    private final Removals removals;
    private final CommittedConsentQuery consents;
    private final InstanceLlmSettingsService settings;
    private final PersonalModelAssignmentRepository assignments;
    private final LlmModelPriceRepository prices;
    private final PersonalDispatchGrant grants;
    private final LlmUsageEventRepository usage;
    private final PersonalCalls ownCalls;
    private final LlmBudgetRepository budgets;
    private final ObjectProvider<RunModelCalls> calls;
    /** One series for each result, registered at start, so an alert reads a rate from zero. */
    private final Counter granted;

    private final Map<PersonalGrant.Reason, Counter> refusals = new EnumMap<>(PersonalGrant.Reason.class);

    PersonalModelAdmissionAdapter(
            Removals removals,
            CommittedConsentQuery consents,
            InstanceLlmSettingsService settings,
            PersonalModelAssignmentRepository assignments,
            LlmModelPriceRepository prices,
            PersonalDispatchGrant grants,
            LlmUsageEventRepository usage,
            PersonalCalls ownCalls,
            LlmBudgetRepository budgets,
            ObjectProvider<RunModelCalls> calls,
            MeterRegistry meters) {
        this.removals = removals;
        this.consents = consents;
        this.settings = settings;
        this.assignments = assignments;
        this.prices = prices;
        this.grants = grants;
        this.usage = usage;
        this.ownCalls = ownCalls;
        this.budgets = budgets;
        this.calls = calls;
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
        if (!removals.holdForAccount(accountId, Removals.AccountWrite.RECORD))
            return PersonalReadiness.PERSON_UNAVAILABLE;
        return statusWithFenceHeld(accountId);
    }

    @Override
    @Transactional(propagation = Propagation.MANDATORY)
    public PersonalAdmission admit(long accountId) {
        if (!removals.holdForAccount(accountId, Removals.AccountWrite.RECORD)) {
            return new PersonalAdmission.Refused(PersonalReadiness.PERSON_UNAVAILABLE);
        }
        return decideWithFenceHeld(accountId, settings.personalCaps());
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
        if (!removals.holdForAccount(route.accountId(), Removals.AccountWrite.RECORD))
            return PersonalResultAuthority.CONSENT_CHANGED;
        return PersonalAdmissionPolicy.authorizeResult(
                consents.committedConsent(route.accountId()).orElse(null), route.tier());
    }

    /**
     * The caller already holds the fence. Scanning identities again with the account row held could wait on
     * erasure of a newly linked identity while that erasure waits for the account row.
     */
    PersonalReadiness statusWithFenceHeld(long accountId) {
        var caps = settings.personalCaps();
        return switch (decideWithFenceHeld(accountId, caps)) {
            case PersonalAdmission.Admitted _ -> capacity(accountId, caps);
            case PersonalAdmission.Refused refused -> refused.reason();
        };
    }

    /** The person's own steps come first: only a route that the policy admits can still find no call to run on. */
    private PersonalAdmission decideWithFenceHeld(long accountId, PersonalCaps instance) {
        PersonalAdmission decided = PersonalAdmissionPolicy.admit(
                accountId,
                consents.committedConsent(accountId).orElse(null),
                instance.shared(),
                instance.account(),
                slots());
        if (decided instanceof PersonalAdmission.Admitted && calls.getIfAvailable() == null)
            return new PersonalAdmission.Refused(PersonalReadiness.NOT_SET_UP);
        return decided;
    }

    /** This snapshot explains a pause. Only the dispatch grant can promise room for a specific call. */
    private PersonalReadiness capacity(long accountId, PersonalCaps caps) {
        var at = usage.databaseClock();
        var month = MonthWindow.of(YearMonth.from(at.atOffset(ZoneOffset.UTC)));
        var local = ownCalls.spend(accountId, month);
        if (local.getAccount().compareTo(Objects.requireNonNull(caps.account())) >= 0)
            return PersonalReadiness.PERSONAL_LIMIT;
        if (local.getUnknown() || local.getShared().compareTo(Objects.requireNonNull(caps.shared())) >= 0)
            return PersonalReadiness.ORGANIZATION_LIMIT;
        if (budgets.organizationBalance(at).filter(LlmBudget.Balance::blocked).isPresent())
            return PersonalReadiness.ORGANIZATION_LIMIT;
        var installation = budgets.installationBalance(at).orElse(null);
        if (installation != null && installation.blocked()) return PersonalReadiness.INSTALLATION_LIMIT;
        return PersonalReadiness.READY;
    }

    private List<PersonalModelSlot> slots() {
        List<PersonalModelAssignment> assigned = assignments.findAllWithModel();
        Map<Long, LlmModelPrice> current = prices
                .findByModelIdInAndEffectiveToIsNull(
                        assigned.stream().map(slot -> slot.getModel().getId()).toList())
                .stream()
                .collect(Collectors.toMap(price -> price.getModel().getId(), Function.identity()));
        return assigned.stream()
                .map(slot -> PersonalModelSlot.of(
                        slot.getTier(),
                        slot.getModel(),
                        current.get(slot.getModel().getId())))
                .toList();
    }
}

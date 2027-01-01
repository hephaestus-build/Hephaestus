package de.tum.cit.aet.hephaestus.ai.budgets.config;

import de.tum.cit.aet.hephaestus.accounts.account.domain.Account;
import de.tum.cit.aet.hephaestus.accounts.account.domain.AiChoice;
import de.tum.cit.aet.hephaestus.accounts.account.spi.CommittedConsentQuery.Consent;
import de.tum.cit.aet.hephaestus.ai.models.LlmModel;
import de.tum.cit.aet.hephaestus.ai.models.LlmModelPrice;
import de.tum.cit.aet.hephaestus.ai.models.ModelLimits;
import de.tum.cit.aet.hephaestus.ai.models.ModelVisibility;
import de.tum.cit.aet.hephaestus.ai.models.config.PersonalModelProblem;
import de.tum.cit.aet.hephaestus.ai.models.run.personal.PersonalAdmission;
import de.tum.cit.aet.hephaestus.ai.models.run.personal.PersonalGrant;
import de.tum.cit.aet.hephaestus.ai.models.run.personal.PersonalReadiness;
import de.tum.cit.aet.hephaestus.ai.models.run.personal.PersonalResultAuthority;
import de.tum.cit.aet.hephaestus.ai.models.run.personal.PersonalRoute;
import de.tum.cit.aet.hephaestus.organizations.workspaces.contract.DataHandlingTier;
import java.math.BigDecimal;
import java.util.Comparator;
import java.util.List;
import java.util.Objects;
import java.util.stream.Stream;
import org.jspecify.annotations.Nullable;

/**
 * Readiness, admission and result authorization of a personal conversation, as pure functions. The first failing check
 * wins: the account, the AI choice, the confirmed personal scope, both caps, then an eligible model within the choice.
 */
public final class PersonalAdmissionPolicy {

    private PersonalAdmissionPolicy() {}

    /**
     * One assigned tier as admission reads it: {@code declared} is the model's current operator tier, {@code enabled}
     * covers the model and its connection, and {@code priceId} is its current price row, {@code null} when it has none.
     */
    public record Slot(
            DataHandlingTier tier,
            long modelId,
            long connectionId,
            DataHandlingTier declared,
            boolean enabled,
            @Nullable Long priceId,
            boolean billsEveryRate,
            ModelLimits limits) {
        /** The model as the catalog has it now, as a slot of {@code tier}. */
        public static Slot of(DataHandlingTier tier, LlmModel model, @Nullable LlmModelPrice price) {
            return new Slot(
                    tier,
                    Objects.requireNonNull(model.getId()),
                    Objects.requireNonNull(model.getConnection().getId()),
                    model.getDataHandlingTier(),
                    model.getVisibility() == ModelVisibility.PUBLIC
                            && model.isEnabled()
                            && model.getConnection().isEnabled(),
                    price == null ? null : price.getId(),
                    PersonalAdmissionPolicy.billsEveryRate(price),
                    model.limits());
        }
    }

    /** The consent checks; {@code null} when they allow a personal conversation. */
    public static @Nullable PersonalReadiness consentRefusal(@Nullable Consent consent) {
        if (consent == null || consent.status() != Account.Status.ACTIVE) return PersonalReadiness.PERSON_UNAVAILABLE;
        if (consent.aiChoice() == null) return PersonalReadiness.CHOOSE_AI;
        if (consent.aiChoice() == AiChoice.NO_AI) return PersonalReadiness.AI_OFF;
        if (consent.aiPersonalScopeAt() == null) return PersonalReadiness.CONFIRM_SCOPE;
        return null;
    }

    /** A zero cap still admits: it pauses spend, which each dispatch checks. */
    public static PersonalAdmission admit(
            long accountId,
            @Nullable Consent consent,
            @Nullable BigDecimal sharedCap,
            @Nullable BigDecimal accountCap,
            List<Slot> slots) {
        PersonalReadiness refusal = consentRefusal(consent);
        if (refusal != null) return new PersonalAdmission.Refused(refusal);
        if (sharedCap == null || accountCap == null) return new PersonalAdmission.Refused(PersonalReadiness.NOT_SET_UP);
        DataHandlingTier ceiling =
                Objects.requireNonNull(ceiling(Objects.requireNonNull(consent).aiChoice()));
        return slots.stream()
                .filter(slot -> eligible(slot, ceiling))
                // The loosest eligible tier within the choice, so a cloud choice falls back to an in-house model.
                .max(Comparator.comparing(slot -> slot.tier() == DataHandlingTier.CLOUD))
                .<PersonalAdmission>map(slot -> new PersonalAdmission.Admitted(new PersonalRoute(
                        accountId,
                        slot.modelId(),
                        slot.connectionId(),
                        slot.tier(),
                        Objects.requireNonNull(slot.priceId()),
                        Objects.requireNonNull(slot.limits().contextWindow()),
                        Objects.requireNonNull(slot.limits().maxOutputTokens()))))
                .orElse(new PersonalAdmission.Refused(PersonalReadiness.NOT_SET_UP));
    }

    /** Only the account and its consent decide; a reassignment or a catalog edit does not stop a granted answer. */
    public static PersonalResultAuthority authorizeResult(@Nullable Consent consent, DataHandlingTier tier) {
        if (consentRefusal(consent) != null) return PersonalResultAuthority.CONSENT_CHANGED;
        DataHandlingTier ceiling = ceiling(Objects.requireNonNull(consent).aiChoice());
        return ceiling != null && tier.isWithin(ceiling)
                ? PersonalResultAuthority.AUTHORIZED
                : PersonalResultAuthority.CONSENT_CHANGED;
    }

    /**
     * The account and its consent at a dispatch grant, against the frozen tier: a choice that no longer covers it is a
     * changed consent. {@code null} when they still allow the call.
     */
    public static PersonalGrant.@Nullable Reason grantConsentRefusal(@Nullable Consent consent, DataHandlingTier tier) {
        PersonalReadiness refusal = consentRefusal(consent);
        if (refusal == PersonalReadiness.PERSON_UNAVAILABLE) return PersonalGrant.Reason.PERSON_UNAVAILABLE;
        if (refusal != null || authorizeResult(consent, tier) != PersonalResultAuthority.AUTHORIZED)
            return PersonalGrant.Reason.CONSENT_CHANGED;
        return null;
    }

    /**
     * Whether the operator still serves a frozen route: the tier's slot names its model, the model still runs on its
     * connection under its tier and is eligible as admission reads it, and both caps are set and above zero. A reprice
     * that keeps every rate still serves: the calls are billed at the frozen price.
     *
     * @param current the frozen model as it is now, with its current price; {@code null} when it is gone
     */
    public static boolean operatorServes(
            PersonalRoute route,
            @Nullable Long slotModelId,
            @Nullable Slot current,
            @Nullable BigDecimal sharedCap,
            @Nullable BigDecimal accountCap) {
        return current != null
                && Objects.equals(slotModelId, route.modelId())
                && current.modelId() == route.modelId()
                && current.connectionId() == route.connectionId()
                && current.tier() == route.tier()
                && eligible(current, route.tier())
                && sharedCap != null
                && sharedCap.signum() > 0
                && accountCap != null
                && accountCap.signum() > 0;
    }

    /** Whether {@code increment} fits under both caps beside what the month already counts against each. */
    public static boolean fits(
            BigDecimal increment,
            BigDecimal sharedSpend,
            BigDecimal accountSpend,
            BigDecimal sharedCap,
            BigDecimal accountCap) {
        return sharedSpend.add(increment).compareTo(sharedCap) <= 0
                && accountSpend.add(increment).compareTo(accountCap) <= 0;
    }

    /**
     * Whether a price bounds every token kind that a call can bill. A missing cache rate would price those tokens at
     * zero, so a priced model needs all four rates. A model with no metered cost needs none.
     */
    public static boolean billsEveryRate(@Nullable LlmModelPrice price) {
        if (price == null) return false;
        return switch (price.getPricingMode()) {
            case NO_CHARGE -> true;
            case PRICED ->
                Stream.of(
                                price.getPer1mInputUsd(),
                                price.getPer1mOutputUsd(),
                                price.getPer1mCacheReadUsd(),
                                price.getPer1mCacheWriteUsd())
                        .allMatch(Objects::nonNull);
            case UNPRICED -> false;
        };
    }

    private static boolean eligible(Slot slot, DataHandlingTier ceiling) {
        // An operator edit in place moves the model out of its tier, and an undeclared model has no tier.
        return slot.declared() == slot.tier() && slot.tier().isWithin(ceiling) && problem(slot) == null;
    }

    /** Why the model itself cannot answer, apart from its tier; {@code null} when it can. */
    public static @Nullable PersonalModelProblem problem(Slot slot) {
        if (!slot.enabled()) return PersonalModelProblem.DISABLED;
        if (slot.priceId() == null || !slot.billsEveryRate()) return PersonalModelProblem.PRICE_INCOMPLETE;
        Integer context = slot.limits().contextWindow();
        Integer output = slot.limits().maxOutputTokens();
        return context != null && context > 0 && output != null && output > 0
                ? null
                : PersonalModelProblem.LIMITS_UNKNOWN;
    }

    /** The loosest tier that the choice allows; {@code null} for none. */
    private static @Nullable DataHandlingTier ceiling(@Nullable AiChoice choice) {
        return switch (Objects.requireNonNull(choice)) {
            case NO_AI -> null;
            case IN_HOUSE_ONLY -> DataHandlingTier.IN_HOUSE;
            case CLOUD -> DataHandlingTier.CLOUD;
        };
    }
}

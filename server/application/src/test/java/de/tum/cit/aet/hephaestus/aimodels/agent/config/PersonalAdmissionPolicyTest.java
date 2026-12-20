package de.tum.cit.aet.hephaestus.aimodels.agent.config;

import static org.assertj.core.api.Assertions.assertThat;

import de.tum.cit.aet.hephaestus.accounts.core.auth.domain.Account;
import de.tum.cit.aet.hephaestus.accounts.core.auth.domain.AiChoice;
import de.tum.cit.aet.hephaestus.accounts.core.auth.spi.CommittedConsentQuery.Consent;
import de.tum.cit.aet.hephaestus.agentruns.run.personal.PersonalAdmission;
import de.tum.cit.aet.hephaestus.agentruns.run.personal.PersonalReadiness;
import de.tum.cit.aet.hephaestus.agentruns.run.personal.PersonalResultAuthority;
import de.tum.cit.aet.hephaestus.agentruns.run.personal.PersonalRoute;
import de.tum.cit.aet.hephaestus.aimodels.agent.catalog.LlmModelPrice;
import de.tum.cit.aet.hephaestus.aimodels.agent.catalog.ModelLimits;
import de.tum.cit.aet.hephaestus.aimodels.agent.catalog.PricingMode;
import de.tum.cit.aet.hephaestus.testconfig.BaseUnitTest;
import de.tum.cit.aet.hephaestus.workspaces.spi.DataHandlingTier;
import java.math.BigDecimal;
import java.time.Instant;
import java.util.List;
import java.util.stream.Stream;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;

class PersonalAdmissionPolicyTest extends BaseUnitTest {

    private static final DataHandlingTier IN_HOUSE = DataHandlingTier.IN_HOUSE;
    private static final DataHandlingTier CLOUD = DataHandlingTier.CLOUD;
    private static final ModelLimits LIMITS = ModelLimits.of(null, 100_000, 4_000, null, null);
    private static final BigDecimal CAP = BigDecimal.TEN;

    @ParameterizedTest(name = "{0}")
    @MethodSource("consentRows")
    void shouldRefuseByTheFirstFailingConsentCheck(String row, @Nullable Consent consent, PersonalReadiness expected) {
        assertThat(admit(consent, CAP, CAP, slot(CLOUD))).isEqualTo(new PersonalAdmission.Refused(expected));
    }

    static Stream<Arguments> consentRows() {
        return Stream.of(
                Arguments.of("no account", null, PersonalReadiness.PERSON_UNAVAILABLE),
                Arguments.of(
                        "blocked",
                        new Consent(Account.Status.BLOCKED, AiChoice.CLOUD, Instant.now()),
                        PersonalReadiness.PERSON_UNAVAILABLE),
                Arguments.of("never chose", consent(null, Instant.now()), PersonalReadiness.CHOOSE_AI),
                Arguments.of("turned AI off", consent(AiChoice.NO_AI, Instant.now()), PersonalReadiness.AI_OFF),
                Arguments.of("scope not confirmed", consent(AiChoice.CLOUD, null), PersonalReadiness.CONFIRM_SCOPE));
    }

    @Test
    void shouldNotBeSetUpWhenEitherCapIsUnset() {
        assertThat(admit(cloud(), null, CAP, slot(CLOUD))).isEqualTo(notSetUp());
        assertThat(admit(cloud(), CAP, null, slot(CLOUD))).isEqualTo(notSetUp());
    }

    @Test
    void shouldAdmitWhenACapIsZeroBecauseEachDispatchChecksThePause() {
        assertThat(admit(cloud(), BigDecimal.ZERO, BigDecimal.ZERO, slot(CLOUD)))
                .isInstanceOf(PersonalAdmission.Admitted.class);
    }

    @ParameterizedTest(name = "{0}")
    @MethodSource("ineligibleSlots")
    void shouldNotBeSetUpWhenNoAssignedModelIsEligible(String row, PersonalAdmissionPolicy.Slot slot) {
        assertThat(admit(consent(AiChoice.IN_HOUSE_ONLY, Instant.now()), CAP, CAP, slot))
                .isEqualTo(notSetUp());
    }

    static Stream<Arguments> ineligibleSlots() {
        return Stream.of(
                Arguments.of("model or connection disabled", slot(IN_HOUSE, IN_HOUSE, false, 7L, true, LIMITS)),
                Arguments.of("operator edited out of the tier", slot(IN_HOUSE, CLOUD, true, 7L, true, LIMITS)),
                Arguments.of(
                        "operator undeclared", slot(IN_HOUSE, DataHandlingTier.UNDECLARED, true, 7L, true, LIMITS)),
                Arguments.of("no price", slot(IN_HOUSE, IN_HOUSE, true, null, true, LIMITS)),
                Arguments.of("a rate missing", slot(IN_HOUSE, IN_HOUSE, true, 7L, false, LIMITS)),
                Arguments.of("no context window", slot(IN_HOUSE, IN_HOUSE, true, 7L, true, ModelLimits.NONE)),
                Arguments.of("cloud model under an in-house choice", slot(CLOUD)));
    }

    @Test
    void shouldFallBackToAnEligibleInHouseModelUnderACloudChoice() {
        var admitted = admit(cloud(), CAP, CAP, slot(CLOUD, CLOUD, false, 7L, true, LIMITS), slot(IN_HOUSE));

        assertThat(admitted).isEqualTo(new PersonalAdmission.Admitted(route(IN_HOUSE)));
    }

    @Test
    void shouldTakeTheLoosestEligibleTierAndFreezeItsRoute() {
        assertThat(admit(cloud(), CAP, CAP, slot(IN_HOUSE), slot(CLOUD)))
                .isEqualTo(new PersonalAdmission.Admitted(route(CLOUD)));
    }

    @Test
    void shouldRefuseTheResultOnlyWhenConsentNoLongerCoversTheRoute() {
        Consent inHouse = consent(AiChoice.IN_HOUSE_ONLY, Instant.now());

        assertThat(PersonalAdmissionPolicy.authorizeResult(inHouse, IN_HOUSE))
                .isEqualTo(PersonalResultAuthority.AUTHORIZED);
        assertThat(PersonalAdmissionPolicy.authorizeResult(inHouse, CLOUD))
                .as("the choice was lowered below the route")
                .isEqualTo(PersonalResultAuthority.CONSENT_CHANGED);
        assertThat(PersonalAdmissionPolicy.authorizeResult(consent(AiChoice.NO_AI, Instant.now()), IN_HOUSE))
                .isEqualTo(PersonalResultAuthority.CONSENT_CHANGED);
        assertThat(PersonalAdmissionPolicy.authorizeResult(consent(AiChoice.CLOUD, null), IN_HOUSE))
                .isEqualTo(PersonalResultAuthority.CONSENT_CHANGED);
    }

    @Test
    void shouldBillEveryRateOnlyWithAllFourRatesOrNoCharge() {
        assertThat(PersonalAdmissionPolicy.billsEveryRate(price(PricingMode.PRICED, "1")))
                .isTrue();
        assertThat(PersonalAdmissionPolicy.billsEveryRate(price(PricingMode.PRICED, null)))
                .as("no cache-write rate")
                .isFalse();
        assertThat(PersonalAdmissionPolicy.billsEveryRate(price(PricingMode.NO_CHARGE, null)))
                .isTrue();
        assertThat(PersonalAdmissionPolicy.billsEveryRate(price(PricingMode.UNPRICED, null)))
                .isFalse();
        assertThat(PersonalAdmissionPolicy.billsEveryRate(null)).isFalse();
    }

    private static PersonalAdmission admit(
            @Nullable Consent consent,
            @Nullable BigDecimal shared,
            @Nullable BigDecimal account,
            PersonalAdmissionPolicy.Slot... slots) {
        return PersonalAdmissionPolicy.admit(42L, consent, shared, account, List.of(slots));
    }

    private static PersonalAdmission notSetUp() {
        return new PersonalAdmission.Refused(PersonalReadiness.NOT_SET_UP);
    }

    private static Consent cloud() {
        return consent(AiChoice.CLOUD, Instant.now());
    }

    private static Consent consent(@Nullable AiChoice choice, @Nullable Instant scopeAt) {
        return new Consent(Account.Status.ACTIVE, choice, scopeAt);
    }

    private static PersonalAdmissionPolicy.Slot slot(DataHandlingTier tier) {
        return slot(tier, tier, true, tier == CLOUD ? 8L : 7L, true, LIMITS);
    }

    private static PersonalAdmissionPolicy.Slot slot(
            DataHandlingTier tier,
            DataHandlingTier declared,
            boolean enabled,
            @Nullable Long priceId,
            boolean billsEveryRate,
            ModelLimits limits) {
        long model = tier == CLOUD ? 2L : 1L;
        return new PersonalAdmissionPolicy.Slot(
                tier, model, model * 10, declared, enabled, priceId, billsEveryRate, limits);
    }

    private static PersonalRoute route(DataHandlingTier tier) {
        long model = tier == CLOUD ? 2L : 1L;
        return new PersonalRoute(42L, model, model * 10, tier, tier == CLOUD ? 8L : 7L, 100_000, 4_000);
    }

    private static LlmModelPrice price(PricingMode mode, @Nullable String cacheWrite) {
        LlmModelPrice price = new LlmModelPrice();
        price.setPricingMode(mode);
        if (mode == PricingMode.PRICED) {
            price.setPer1mInputUsd(BigDecimal.ONE);
            price.setPer1mOutputUsd(BigDecimal.ONE);
            price.setPer1mCacheReadUsd(BigDecimal.ONE);
            price.setPer1mCacheWriteUsd(cacheWrite == null ? null : new BigDecimal(cacheWrite));
        }
        return price;
    }
}

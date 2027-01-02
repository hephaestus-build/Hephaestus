package de.tum.cit.aet.hephaestus.ai.budgets.config;

import de.tum.cit.aet.hephaestus.accounts.account.spi.CommittedConsentQuery;
import de.tum.cit.aet.hephaestus.ai.budgets.LlmAdmissionService;
import de.tum.cit.aet.hephaestus.ai.budgets.LlmBudgetService.MonthWindow;
import de.tum.cit.aet.hephaestus.ai.budgets.LlmUsageRecorder;
import de.tum.cit.aet.hephaestus.ai.models.InstanceLlmSettingsRepository;
import de.tum.cit.aet.hephaestus.ai.models.InstanceLlmSettingsService;
import de.tum.cit.aet.hephaestus.ai.models.LlmModel;
import de.tum.cit.aet.hephaestus.ai.models.LlmModelPrice;
import de.tum.cit.aet.hephaestus.ai.models.LlmModelPriceRepository;
import de.tum.cit.aet.hephaestus.ai.models.LlmModelRepository;
import de.tum.cit.aet.hephaestus.ai.models.LlmPriceSnapshot;
import de.tum.cit.aet.hephaestus.ai.models.config.ModelAssignmentLimits;
import de.tum.cit.aet.hephaestus.ai.models.config.PersonalModelAssignmentRepository;
import de.tum.cit.aet.hephaestus.ai.models.config.PersonalModelSlot;
import de.tum.cit.aet.hephaestus.ai.models.run.personal.PersonalAttemptCredential;
import de.tum.cit.aet.hephaestus.ai.models.run.personal.PersonalAttemptLeases;
import de.tum.cit.aet.hephaestus.ai.models.run.personal.PersonalGrant;
import de.tum.cit.aet.hephaestus.ai.models.run.personal.PersonalRoute;
import de.tum.cit.aet.hephaestus.ai.usage.LlmUsageEvent;
import de.tum.cit.aet.hephaestus.ai.usage.LlmUsageEventRepository;
import de.tum.cit.aet.hephaestus.ai.usage.UsageCallState;
import de.tum.cit.aet.hephaestus.ai.usage.UsageSourceType;
import de.tum.cit.aet.hephaestus.platform.persistence.TimeOrderedIds;
import de.tum.cit.aet.hephaestus.platform.privacy.spi.Removals;
import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.Instant;
import java.time.YearMonth;
import java.time.ZoneOffset;
import java.util.Objects;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import org.jspecify.annotations.Nullable;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * The dispatch grant of one personal model call, in one transaction with its locks in a fixed order: the account's
 * person-data write fence and then its row, the attempt's lease, the instance settings row, the frozen model and
 * its connection, a reused usage row, then the installation, organization
 * and personal budgets. The open usage row that it writes is the grant and the hold, and it commits before the call leaves.
 * Which changes refuse the call, and the cutoff for each: docs/contributor/transactions.mdx § 6, Concurrent writers.
 */
@Service
@RequiredArgsConstructor
class PersonalDispatchGrant {

    private final Removals removals;
    private final CommittedConsentQuery consents;
    private final ObjectProvider<PersonalAttemptLeases> leases;
    private final InstanceLlmSettingsRepository settings;
    private final PersonalModelAssignmentRepository assignments;
    private final LlmModelRepository models;
    private final LlmModelPriceRepository prices;
    private final LlmUsageEventRepository usage;
    private final PersonalCalls ownCalls;
    private final LlmUsageRecorder recorder;

    @Transactional
    public PersonalGrant grant(
            PersonalAttemptCredential credential, @Nullable BigDecimal boundUsd, @Nullable UUID reuseCallId) {
        PersonalRoute route = credential.route();
        long account = credential.accountId();
        // The fence holds the account's identities, then its row FOR SHARE, and admits only an active account.
        if (!removals.holdForAccount(account, Removals.AccountWrite.RECORD))
            return refused(PersonalGrant.Reason.PERSON_UNAVAILABLE);
        // The lease holds the attempt row FOR SHARE, so a reclaim waits for this grant to end.
        if (!leaseHeld(credential)) return refused(PersonalGrant.Reason.STALE_ATTEMPT);
        PersonalGrant.Reason consent = PersonalAdmissionPolicy.grantConsentRefusal(
                consents.committedConsent(account).orElse(null), route.tier());
        if (consent != null) return refused(consent);

        // One personal debit at a time: every edit of the slots and the caps locks this row too.
        if (settings.findByIdForUpdate(InstanceLlmSettingsService.SINGLETON_ID).isEmpty())
            return refused(PersonalGrant.Reason.OPERATOR_STOPPED);
        var caps = settings.personalCaps().orElse(InstanceLlmSettingsRepository.PersonalCaps.NONE);
        // The frozen model and its connection, against an operator edit, a disable or a price change.
        boolean held = assignments
                .shareModelAndConnection(route.modelId(), route.connectionId())
                .isPresent();
        LlmModel model = held ? models.findById(route.modelId()).orElse(null) : null;
        LlmModelPrice frozen = prices.findById(route.priceId())
                .filter(price -> Objects.equals(price.getModel().getId(), route.modelId()))
                .filter(PersonalModelSlot::billsEveryRate)
                .orElse(null);
        if (model == null
                || frozen == null
                || !PersonalAdmissionPolicy.operatorServes(
                        route,
                        assignments.slotModel(route.tier().name()).orElse(null),
                        current(route, model),
                        caps.shared(),
                        caps.account())) return refused(PersonalGrant.Reason.OPERATOR_STOPPED);

        // The sign before the rounding: a negative fraction of a microdollar rounds up to zero.
        if (boundUsd == null || boundUsd.signum() < 0) return refused(PersonalGrant.Reason.UNBOUNDED);
        BigDecimal bound = boundUsd.setScale(LlmPriceSnapshot.LEDGER_SCALE, RoundingMode.CEILING);
        if (bound.compareTo(LlmPriceSnapshot.MAX_COST) > 0) return refused(PersonalGrant.Reason.UNBOUNDED);
        LlmUsageEvent reused = null;
        if (reuseCallId != null) {
            reused = ownCalls.lock(reuseCallId)
                    .filter(row -> reusable(row, credential))
                    .orElse(null);
            if (reused == null) return refused(PersonalGrant.Reason.UNBOUNDED);
        }

        var installation = recorder.lockInstallationBudget();
        var organization = recorder.lockOrganizationBudget();
        if (settings.lockPersonalBudget().isEmpty()) return refused(PersonalGrant.Reason.OPERATOR_STOPPED);

        // One clock, after every lock: it sets the month, the reuse rule's month and the row's date. now() is the
        // transaction's start, which can lie before midnight while the locks waited.
        Instant at = usage.databaseClock();
        YearMonth thisMonth = YearMonth.from(at.atOffset(ZoneOffset.UTC));
        MonthWindow month = MonthWindow.of(thisMonth);
        // The reuse rule reaches back one month: a row of this month is reused, a row of last month is ended and held
        // again, and any other row names no send that this resend repeats.
        if (reused != null
                && (!reused.getOccurredAt().isBefore(month.to())
                        || reused.getOccurredAt()
                                .isBefore(
                                        MonthWindow.of(thisMonth.minusMonths(1)).from())))
            return refused(PersonalGrant.Reason.UNBOUNDED);
        var spend = ownCalls.spend(account, month);
        // Nobody knows what such a call cost, so nothing bounds this month's spend until a trusted measurement prices
        // it
        // or the month ends.
        if (spend.getUnknown()) return refused(PersonalGrant.Reason.UNKNOWN_SPEND);
        LlmUsageEvent sameMonth = reused != null && !reused.getOccurredAt().isBefore(month.from()) ? reused : null;
        // A resend in the same month counts once: only what its bound adds to the held one.
        BigDecimal increment = sameMonth == null
                ? bound
                : bound.subtract(Objects.requireNonNull(sameMonth.getCostBoundUsd()))
                        .max(BigDecimal.ZERO);
        if (!recorder.fitsPersonalIncrease(installation, increment, at))
            return refused(PersonalGrant.Reason.INSTALLATION_CAPACITY);
        if (!recorder.fitsOrganizationIncrease(organization, increment, at))
            return refused(PersonalGrant.Reason.CAPACITY);
        if (!PersonalAdmissionPolicy.fits(
                increment,
                spend.getShared(),
                spend.getAccount(),
                Objects.requireNonNull(caps.shared()),
                Objects.requireNonNull(caps.account()))) return refused(PersonalGrant.Reason.CAPACITY);

        if (sameMonth != null) {
            // The resend's hold is the earlier send's, raised by the increment that was checked.
            UUID callId = sameMonth.getId();
            recorder.raisePersonalBound(callId, bound);
            return new PersonalGrant.Granted(callId);
        }
        // The earlier send of last month was refused unbilled: it ends at no cost, and the resend holds this month.
        if (reused != null) recorder.complete(reused.getId(), null, LlmUsageEvent.CallUsage.NONE);
        UUID callId = TimeOrderedIds.next();
        recorder.openPersonal(new LlmUsageEvent.PersonalOpenCall(
                callId,
                account,
                credential.attemptId(),
                Math.toIntExact(credential.leaseEpoch()),
                route.modelId(),
                model.getUpstreamModelId(),
                LlmAdmissionService.instanceSnapshot(frozen),
                bound,
                at.plus(ModelAssignmentLimits.CONVERSATION_CALL_CEILING),
                at));
        return new PersonalGrant.Granted(callId);
    }

    /**
     * Without the runtime's lease bean nothing can prove a lease, so every personal call is refused. The ledger keeps
     * the epoch as an {@code int}, so a larger epoch is refused too.
     */
    private boolean leaseHeld(PersonalAttemptCredential credential) {
        PersonalAttemptLeases bean = leases.getIfAvailable();
        return bean != null
                && credential.route().accountId() == credential.accountId()
                && credential.leaseEpoch() >= 0
                && credential.leaseEpoch() <= Integer.MAX_VALUE
                && bean.isCurrent(credential);
    }

    /** The frozen model as it is now, with its current price, in admission's terms. */
    private PersonalModelSlot current(PersonalRoute route, LlmModel model) {
        return PersonalModelSlot.of(
                route.tier(),
                model,
                prices.findByModelIdAndEffectiveToIsNull(route.modelId()).orElse(null));
    }

    /** Only the attempt's own open row of the same claim, on the same model, holds a resend. */
    private static boolean reusable(LlmUsageEvent row, PersonalAttemptCredential credential) {
        Integer epoch = row.getLeaseEpoch();
        return row.getSourceType() == UsageSourceType.PERSONAL_CONVERSATION
                && row.getCallState() == UsageCallState.OPEN
                && credential.attemptId().equals(row.getSourceId())
                && Long.valueOf(credential.accountId()).equals(row.getPayerAccountId())
                && epoch != null
                && epoch == credential.leaseEpoch()
                && Long.valueOf(credential.route().modelId()).equals(row.getAppliedInstanceModelId())
                && row.getCostBoundUsd() != null;
    }

    private static PersonalGrant refused(PersonalGrant.Reason reason) {
        return new PersonalGrant.Refused(reason);
    }
}

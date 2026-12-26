package de.tum.cit.aet.hephaestus.workflows.proxy;

import de.tum.cit.aet.hephaestus.accounts.privacy.spi.Removals;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnAgentRuntime;
import de.tum.cit.aet.hephaestus.workflows.catalog.LlmModelPriceRepository;
import de.tum.cit.aet.hephaestus.workflows.run.personal.PersonalAttemptCredential;
import de.tum.cit.aet.hephaestus.workflows.run.personal.PersonalAttemptLeases;
import de.tum.cit.aet.hephaestus.workflows.run.personal.PersonalGrant;
import de.tum.cit.aet.hephaestus.workflows.run.personal.PersonalModelAdmission;
import de.tum.cit.aet.hephaestus.workflows.usage.LlmAdmissionService;
import java.math.BigDecimal;
import org.jspecify.annotations.Nullable;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.stereotype.Component;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * The checks of a person's own model call, in the gateway's order: the lease before the wait for the pool and while the
 * call waits, then the dispatch grant, which opens the call's row. Each runs in its own short transaction, outside any
 * wait, and only the grant writes. The AI Mentor answers for the lease; without its bean no lease holds, so no personal
 * call is sent.
 */
@Component
@ConditionalOnAgentRuntime
class PersonalCallChecks {
    private final ObjectProvider<PersonalAttemptLeases> leases;
    private final Removals removals;
    private final PersonalModelAdmission admission;
    private final LlmModelPriceRepository prices;
    private final TransactionTemplate ownTransaction;

    PersonalCallChecks(
            ObjectProvider<PersonalAttemptLeases> leases,
            Removals removals,
            PersonalModelAdmission admission,
            LlmModelPriceRepository prices,
            PlatformTransactionManager transactions) {
        this.leases = leases;
        this.removals = removals;
        this.admission = admission;
        this.prices = prices;
        this.ownTransaction = new TransactionTemplate(transactions);
        this.ownTransaction.setPropagationBehavior(TransactionDefinition.PROPAGATION_REQUIRES_NEW);
    }

    /**
     * Whether the credential still holds its lease: the account's fence first, then the lease, in the order that the
     * dispatch grant takes them. False after a Stop, a reclaim, a lapsed lease or a settled request.
     */
    boolean leaseHeld(PersonalAttemptCredential credential) {
        PersonalAttemptLeases bean = leases.getIfAvailable();
        if (bean == null || credential.route().accountId() != credential.accountId()) return false;
        return Boolean.TRUE.equals(ownTransaction.execute(
                status -> removals.holdForAccount(credential.accountId(), Removals.AccountWrite.RECORD)
                        && bean.isCurrent(credential)));
    }

    /**
     * The dispatch grant of one call: its bound at the route's frozen price, held against the personal purse in the
     * grant's own transaction, which opens the call's row. Every call asks for a new hold, so a call under a later lease
     * epoch never takes an earlier call's row. A price row that is gone gives no bound, which the grant refuses.
     */
    PersonalGrant grant(PersonalAttemptCredential credential, ProxyCallLedger.Bound bound) {
        var frozen = prices.findById(credential.route().priceId()).orElse(null);
        @Nullable
        BigDecimal cost =
                frozen == null ? null : ProxyCallLedger.costBound(LlmAdmissionService.instanceSnapshot(frozen), bound);
        return admission.grant(credential, cost, null);
    }
}

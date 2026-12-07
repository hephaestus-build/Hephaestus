package de.tum.cit.aet.hephaestus.agent.proxy;

import de.tum.cit.aet.hephaestus.agent.catalog.LlmModelPriceRepository;
import de.tum.cit.aet.hephaestus.agent.usage.LlmAdmissionService;
import de.tum.cit.aet.hephaestus.core.privacy.spi.PersonDataWriteFence;
import de.tum.cit.aet.hephaestus.core.runtime.ConditionalOnAgentRuntime;
import de.tum.cit.aet.hephaestus.mentor.spi.PersonalAttemptCredential;
import de.tum.cit.aet.hephaestus.mentor.spi.PersonalAttemptGrants;
import de.tum.cit.aet.hephaestus.mentor.spi.PersonalAttemptLeases;
import de.tum.cit.aet.hephaestus.mentor.spi.PersonalGrant;
import de.tum.cit.aet.hephaestus.mentor.spi.PersonalModelAdmission;
import java.math.BigDecimal;
import org.jspecify.annotations.Nullable;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.stereotype.Component;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * The checks before each model call of a personal attempt, in the proxy's order: the lease, while the call waits for
 * its pool; the grant, after the wait; then the dispatch grant, which opens the call's row. The mentor runtime owns the
 * lease and grant answers, and either bean can be absent from this runtime: then no personal call is sent. Each check
 * runs in its own short transaction, outside any wait. Only the dispatch grant writes.
 */
@Component
@ConditionalOnAgentRuntime
class PersonalCallCheck {

    private final ObjectProvider<PersonalAttemptLeases> leases;
    private final ObjectProvider<PersonalAttemptGrants> grants;
    private final PersonDataWriteFence fence;
    private final PersonalModelAdmission admission;
    private final LlmModelPriceRepository prices;
    private final TransactionTemplate ownTransaction;

    PersonalCallCheck(
            ObjectProvider<PersonalAttemptLeases> leases,
            ObjectProvider<PersonalAttemptGrants> grants,
            PersonDataWriteFence fence,
            PersonalModelAdmission admission,
            LlmModelPriceRepository prices,
            PlatformTransactionManager transactions) {
        this.leases = leases;
        this.grants = grants;
        this.fence = fence;
        this.admission = admission;
        this.prices = prices;
        this.ownTransaction = new TransactionTemplate(transactions);
        this.ownTransaction.setPropagationBehavior(TransactionDefinition.PROPAGATION_REQUIRES_NEW);
    }

    /** Whether this runtime can check a personal call at all. */
    boolean available() {
        return leases.getIfAvailable() != null && grants.getIfAvailable() != null;
    }

    /**
     * Whether the credential still holds its lease: the account's fence first, then the lease, as the dispatch grant
     * takes them. False after a Stop, a reclaim, a lapsed lease or a settled request, and without the lease bean.
     */
    boolean leaseHeld(PersonalAttemptCredential credential) {
        PersonalAttemptLeases bean = leases.getIfAvailable();
        if (bean == null || credential.route().accountId() != credential.accountId()) return false;
        return Boolean.TRUE.equals(ownTransaction.execute(
                status -> fence.holdForAccountRecordWrite(credential.accountId()) && bean.isCurrent(credential)));
    }

    /** The grant's answer for the next call; without the grant bean, an ended grant. */
    PersonalAttemptGrants.GrantCheck beforeCall(PersonalAttemptCredential credential) {
        PersonalAttemptGrants bean = grants.getIfAvailable();
        return bean == null ? PersonalAttemptGrants.GrantCheck.ENDED : bean.beforeCall(credential);
    }

    /**
     * The dispatch grant of one call: its bound at the route's frozen price, held against the personal purse in the
     * grant's own transaction, which opens the call's row. A price row that is gone gives no bound, which the grant
     * refuses.
     */
    PersonalGrant grant(PersonalAttemptCredential credential, ProxyCallLedger.Bound bound) {
        var frozen = prices.findById(credential.route().priceId()).orElse(null);
        @Nullable
        BigDecimal cost =
                frozen == null ? null : ProxyCallLedger.costBound(LlmAdmissionService.instanceSnapshot(frozen), bound);
        return admission.grant(credential, cost, null);
    }
}

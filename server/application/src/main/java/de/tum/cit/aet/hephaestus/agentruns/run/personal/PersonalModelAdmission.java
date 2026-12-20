package de.tum.cit.aet.hephaestus.agentruns.run.personal;

import java.math.BigDecimal;
import java.util.UUID;
import org.jspecify.annotations.Nullable;

/**
 * Whether an account's personal conversation, which has no workspace, may run on the instance's personal model and be
 * paid from its personal purse. AI Models implements it. Readiness and admission share one ordered rule set:
 * the account, then the AI choice and its confirmed personal scope, then both caps, then an eligible model within the
 * choice.
 */
public interface PersonalModelAdmission {
    /**
     * What the person's status view shows. It makes the same decision as {@link #admit} and states nothing about spend.
     * It holds the same fence and account lock, so it needs a read-write READ_COMMITTED transaction, its own or the
     * caller's; a {@code FOR SHARE} lock fails in a read-only one. A caller calls it before it locks any mentor row.
     */
    PersonalReadiness status(long accountId);

    /**
     * Freezes the route of a new attempt. It needs the caller's read-write READ_COMMITTED transaction and first holds
     * the account's person-data write fence, then its row {@code FOR SHARE}. So the caller calls it before it locks any
     * mentor row, in the fence, account, mentor-rows order. A fence that the caller already holds takes no new wait.
     */
    PersonalAdmission admit(long accountId);

    /**
     * Grants one model call of a leased personal attempt and holds its bound against the personal purse. It runs and
     * commits its own transaction, so the caller holds none and sends the call only after a {@link PersonalGrant.Granted}.
     * A change that commits before the grant refuses the call; one that commits after leaves the granted call billable.
     *
     * @param boundUsd the most that the call can cost at the route's frozen price; {@code null} when nothing bounds it
     * @param reuseCallId the open row of this attempt's earlier send, which the provider refused without billing it;
     *     {@code null} for a new hold
     */
    PersonalGrant grant(
            PersonalAttemptCredential credential, @Nullable BigDecimal boundUsd, @Nullable UUID reuseCallId);

    /**
     * Whether the person's consent still covers publishing a result of {@code route}. It needs the caller's transaction,
     * takes the same fence and account lock as {@link #admit} and nothing else, and needs no capacity. The caller calls it
     * before it locks any mentor row. A changed model or assignment does not
     * refuse here: the calls that produced the result were granted already.
     */
    PersonalResultAuthority authorizeResult(PersonalRoute route);
}

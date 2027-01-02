package de.tum.cit.aet.hephaestus.accounts.account.access;

import de.tum.cit.aet.hephaestus.platform.audit.AuditLedger;
import de.tum.cit.aet.hephaestus.platform.audit.Audited;
import java.lang.annotation.ElementType;
import java.lang.annotation.Retention;
import java.lang.annotation.RetentionPolicy;
import java.lang.annotation.Target;

/**
 * Marks a mutation that runs only for a caller who signed in recently.
 *
 * <p>The counterpart to {@link RecentSignInExempt}: {@code RecentSignInByDefaultArchTest} requires every
 * instance-admin mutation handler, every workspace role mutation, each listed workspace credential mutation
 * and every delete handler to carry exactly one of the two, so a new
 * administrative action cannot reach main without a recorded decision about re-authentication — the same shape
 * {@link Audited} gives the audit trail.
 *
 * <p>The interceptor records a refusal on the handler's auth event type or, for a handler whose successful calls
 * go to another ledger, on {@link #refusal()}.
 */
@Target({ElementType.METHOD, ElementType.ANNOTATION_TYPE})
@Retention(RetentionPolicy.RUNTIME)
public @interface RequiresRecentSignIn {
    /** Which calls of the handler ask for it. */
    When value() default When.EVERY_CALL;

    /**
     * The {@code auth_event} type that a refusal is recorded on, for a handler whose {@link Audited} names another
     * ledger. Empty: the type that the handler declares for {@link AuditLedger#AUTH_EVENT}.
     */
    String refusal() default "";

    /** A request that can start provider authorization instead of supplying a credential. */
    interface OptionalCredential {
        boolean suppliesCredential();
    }

    enum When {
        /** Ask only when the request supplies a credential. */
        INLINE_CREDENTIAL,
        /** Every call, asked before the handler runs. */
        EVERY_CALL,
        /**
         * A workspace membership change that grants, demotes or removes an owner. The member's current role and the
         * target role decide together, and the current role is known only under the workspace lock, so
         * {@code MembershipService} asks there, with the same policy, and records a refusal on
         * {@code WORKSPACE_OWNER_CHANGE}. The contributor guide on instance administration owns the rule.
         */
        OWNER_CHANGE,
    }
}

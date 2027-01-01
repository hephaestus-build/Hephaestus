package de.tum.cit.aet.hephaestus.context.commands.action;

/**
 * Why an action ended. Every ended action records one; the database CHECK lists the same names. A kind's own detail
 * (an SMTP reply class, a provider status) stays in its metrics and its domain row.
 */
public enum ActionStopReason {
    /** The provider confirmed the effect. */
    COMPLETED,
    /** The provider refused it for good, such as an SMTP 5xx reply. */
    REJECTED,
    /** The recipient or target is not valid, or no longer exists. */
    RECIPIENT_UNAVAILABLE,
    /** This instance has no transport configured for the kind. */
    NOT_CONFIGURED,
    /** Nobody wants it any more: the recipient unsubscribed or lost the role, or its source is gone. */
    WITHDRAWN,
    /** A later generation owns this work copy. */
    SUPERSEDED,
    /** The workspace is not active: suspended, purged or gone. A later resume does not send it. */
    WORKSPACE_INACTIVE,
    /** Silent mode held it back, also when silent mode went off before the action was due. */
    SILENCED,
    /** Mentoring is off for the organization. */
    OFF_FOR_ORGANIZATION,
    /** The workspace has turned off conversations of this kind. */
    OFF_FOR_WORKSPACE,
    /** The connection does not allow conversations of this kind. */
    OFF_FOR_CONNECTION,
    /** Reviews are off for the organization, and the message carries a Finding. */
    REVIEWS_OFF,
    /** A switch that the message obeys was off at some time after the decision. Turning it on again releases nothing. */
    OFF_MEANWHILE,
    /** Every attempt failed before a write could start. */
    ATTEMPTS_EXHAUSTED,
    /** It was no longer timely before an attempt started, or before an attempt that lost its lease wrote anything. */
    EXPIRED,
    /** The deadline passed while the action was held for restore reconciliation. */
    RESTORE_HELD,
    /** A readback proved that the effect does not exist, and nothing should create it now. */
    ABSENT,
    /** A write may have reached the provider, and the outcome is unknown. */
    WRITE_UNCONFIRMED,
    /** The lease expired after a write may have started, and no attempt may follow. */
    LEASE_LOST_AFTER_WRITE,
    /** A restore check could not prove the effect, or the barrier ended the action without proof. It is never sent. */
    RESTORE_UNPROVEN;

    /** Whether the effect may exist at the provider although nobody could prove it. Such an action ends uncertain. */
    public boolean outcomeUnknown() {
        return switch (this) {
            case WRITE_UNCONFIRMED, LEASE_LOST_AFTER_WRITE, RESTORE_UNPROVEN -> true;
            case COMPLETED,
                    REJECTED,
                    RECIPIENT_UNAVAILABLE,
                    NOT_CONFIGURED,
                    WITHDRAWN,
                    SUPERSEDED,
                    WORKSPACE_INACTIVE,
                    SILENCED,
                    OFF_FOR_ORGANIZATION,
                    OFF_FOR_WORKSPACE,
                    OFF_FOR_CONNECTION,
                    REVIEWS_OFF,
                    OFF_MEANWHILE,
                    ATTEMPTS_EXHAUSTED,
                    EXPIRED,
                    RESTORE_HELD,
                    ABSENT -> false;
        };
    }
}

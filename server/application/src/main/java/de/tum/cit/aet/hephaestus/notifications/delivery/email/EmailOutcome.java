package de.tum.cit.aet.hephaestus.notifications.delivery.email;

public enum EmailOutcome {
    /** The relay accepted the message. */
    SENT,
    /** The notification is no longer timely; nothing was sent. */
    EXPIRED,
    /** No {@code spring.mail.host} or no {@code hephaestus.email.from}: the instance does not send email. */
    NOT_CONFIGURED,
    /** Silent Mode is engaged; nothing leaves the instance. */
    SILENT_MODE,
    /** The account has no provider-verified address, so there is nobody to write to. */
    NO_RECIPIENT,
    /** The recipient has disabled this optional notification kind. */
    UNSUBSCRIBED,
    /** The recipient address is not a syntactically valid single mailbox. */
    INVALID_ADDRESS,
    /** The relay classified the address as invalid; no automatic retry. */
    REJECTED,
    /** The relay could not be reached or refused the credentials; a later attempt may succeed. */
    UNAVAILABLE,
    /** Shared relay attempt budget exhausted or unavailable; retry later. */
    RATE_LIMITED,
    /** The relay may have accepted the message, and it did not say. It is never sent again. */
    UNCONFIRMED
}

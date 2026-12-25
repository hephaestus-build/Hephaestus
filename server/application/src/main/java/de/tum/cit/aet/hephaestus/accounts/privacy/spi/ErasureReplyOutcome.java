package de.tum.cit.aet.hephaestus.accounts.privacy.spi;

/**
 * What the delete of a Slack reply, or the removal of a mentor's post, came to for a person's erasure. Only {@link
 * #DELETED} and {@link #ALREADY_GONE} say that the message is gone.
 */
public enum ErasureReplyOutcome {
    DELETED,
    /** The message was gone before. For a reply, only earlier releases tell this from {@link #DELETED}. */
    ALREADY_GONE,
    /** Slack does not show the reply to the app, or never answered: the reply may still be there. */
    NOT_CONFIRMED_GONE,
    NOT_DELETABLE,
    /** Every attempt until the last time answered "not now". */
    DELETE_RETRY_EXHAUSTED,
    /** No Slack connection runs on this server any more. */
    NOT_CONFIGURED;

    public boolean removed() {
        return this == DELETED || this == ALREADY_GONE;
    }
}

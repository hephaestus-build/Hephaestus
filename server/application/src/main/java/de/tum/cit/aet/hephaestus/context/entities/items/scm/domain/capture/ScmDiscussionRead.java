package de.tum.cit.aet.hephaestus.context.entities.items.scm.domain.capture;

import de.tum.cit.aet.hephaestus.context.connections.integrations.ProviderReply;
import de.tum.cit.aet.hephaestus.context.entities.items.scm.domain.capture.ScmDiscussionSource.Outcome;
import org.jspecify.annotations.Nullable;

/**
 * How the read of a discussion ended.
 *
 * @param reason the check that refused the answer, for the log. It never holds the provider's text or a person's data.
 */
public record ScmDiscussionRead(Outcome outcome, @Nullable String reason) {
    public static ScmDiscussionRead of(Outcome outcome) {
        return new ScmDiscussionRead(outcome, null);
    }

    public static ScmDiscussionRead providerError(String reason) {
        return new ScmDiscussionRead(Outcome.PROVIDER_ERROR, reason);
    }

    /** Names the exception's type and the HTTP status only, because its message can hold private data. */
    public static ScmDiscussionRead failed(Exception failure) {
        var refusal = ProviderReply.refusalOf(failure);
        return new ScmDiscussionRead(
                ProviderReply.causeOf(failure, ProviderReply.ThrottleException.class) != null
                        ? Outcome.RATE_LIMITED
                        : Outcome.PROVIDER_ERROR,
                failure.getClass().getSimpleName()
                        + (refusal == null
                                ? ""
                                : " HTTP " + refusal.getStatusCode().value()));
    }
}

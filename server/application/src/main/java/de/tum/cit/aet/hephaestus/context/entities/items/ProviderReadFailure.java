package de.tum.cit.aet.hephaestus.context.entities.items;

import de.tum.cit.aet.hephaestus.context.connections.integrations.ExpiredCredentialException;
import de.tum.cit.aet.hephaestus.context.connections.integrations.ItemParts.AwayException;
import de.tum.cit.aet.hephaestus.context.connections.integrations.ItemParts.Gap;
import de.tum.cit.aet.hephaestus.context.connections.integrations.ProviderReply;
import de.tum.cit.aet.hephaestus.platform.web.errors.DeferredUntilException;
import java.time.Instant;

public final class ProviderReadFailure {
    /** So often a discussion is read at once while the work changes under the read. */
    public static final int READS_OF_CHANGING_WORK = 3;

    private ProviderReadFailure() {}

    public static AwayException keptChanging() {
        return new AwayException(null, new IllegalStateException("The selected work changed during each read"));
    }

    public static Gap gap(Throwable failure) {
        if (ProviderReply.causeOf(failure, SecurityException.class) != null) return Gap.REFUSED;
        var refusal = ProviderReply.refusalOf(failure);
        if (refusal == null) return Gap.UNAVAILABLE;
        var reply = ProviderReply.classify(ProviderReply.signalOf(refusal), Instant.now());
        return reply instanceof ProviderReply.Forbidden || reply instanceof ProviderReply.AuthLost
                ? Gap.REFUSED
                : Gap.UNAVAILABLE;
    }

    /**
     * Throws unless the tool, or our own access check, says something about what was asked for. A limit, an outage, a
     * refused or expired credential or an answer that nobody can use leaves open whether it is still there.
     */
    public static void throwIfAway(RuntimeException failure) {
        if (failure instanceof AwayException away) throw away;
        if (ProviderReply.causeOf(failure, ExpiredCredentialException.class) != null)
            throw new AwayException(null, failure);
        if (ProviderReply.causeOf(failure, SecurityException.class) != null) return;
        var deferred = ProviderReply.causeOf(failure, DeferredUntilException.class);
        if (deferred != null) throw new AwayException(deferred.until(), failure);
        var refusal = ProviderReply.refusalOf(failure);
        if (refusal == null) throw new AwayException(null, failure);
        switch (ProviderReply.classify(ProviderReply.signalOf(refusal), Instant.now())) {
            case ProviderReply.Throttled limited -> throw new AwayException(limited.until(), failure);
            case ProviderReply.NotFound _, ProviderReply.Forbidden _ -> {}
            // A status such as 410 is an answer about the work.
            case ProviderReply.Failed failed when failed.kind() == ProviderReply.FailureKind.CLIENT -> {}
            case ProviderReply.AuthLost _, ProviderReply.Failed _, ProviderReply.Ok _ ->
                throw new AwayException(null, failure);
        }
    }
}

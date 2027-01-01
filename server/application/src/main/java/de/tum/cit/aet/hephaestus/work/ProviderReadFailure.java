package de.tum.cit.aet.hephaestus.work;

import de.tum.cit.aet.hephaestus.connections.integrations.ItemParts.AwayException;
import de.tum.cit.aet.hephaestus.connections.integrations.ItemParts.Gap;
import de.tum.cit.aet.hephaestus.connections.integrations.ProviderReply;
import de.tum.cit.aet.hephaestus.platform.errors.DeferredUntilException;
import de.tum.cit.aet.hephaestus.platform.errors.TransientFailures;
import java.io.IOException;
import java.time.Instant;

public final class ProviderReadFailure {
    private ProviderReadFailure() {}

    public static Gap gap(Throwable failure) {
        if (ProviderReply.causeOf(failure, SecurityException.class) != null) return Gap.REFUSED;
        var refusal = ProviderReply.refusalOf(failure);
        if (refusal == null) return Gap.UNAVAILABLE;
        var reply = ProviderReply.classify(ProviderReply.signalOf(refusal), Instant.now());
        return reply instanceof ProviderReply.Forbidden || reply instanceof ProviderReply.AuthLost
                ? Gap.REFUSED
                : Gap.UNAVAILABLE;
    }

    /** Throws when the tool limits requests or gives no answer. Any other failure says something about this read. */
    public static void throwIfAway(RuntimeException failure) {
        var deferred = ProviderReply.causeOf(failure, DeferredUntilException.class);
        if (deferred != null) throw new AwayException(deferred.until(), failure);
        var refusal = ProviderReply.refusalOf(failure);
        if (refusal != null
                && ProviderReply.classify(ProviderReply.signalOf(refusal), Instant.now())
                        instanceof ProviderReply.Throttled limited) throw new AwayException(limited.until(), failure);
        // A connection that breaks inside the body arrives as a plain IOException.
        if (TransientFailures.isTransient(failure) || ProviderReply.causeOf(failure, IOException.class) != null)
            throw new AwayException(null, failure);
    }
}

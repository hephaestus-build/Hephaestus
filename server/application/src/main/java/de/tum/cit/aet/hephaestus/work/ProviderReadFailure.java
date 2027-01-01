package de.tum.cit.aet.hephaestus.work;

import de.tum.cit.aet.hephaestus.connections.integrations.ItemParts.Gap;
import de.tum.cit.aet.hephaestus.connections.integrations.ProviderReply;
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
}

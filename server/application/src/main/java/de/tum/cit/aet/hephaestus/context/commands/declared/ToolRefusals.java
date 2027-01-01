package de.tum.cit.aet.hephaestus.context.commands.declared;

import de.tum.cit.aet.hephaestus.accounts.identities.spi.IntegrationKind;
import de.tum.cit.aet.hephaestus.context.commands.declared.ActionPerformer.Performed;
import de.tum.cit.aet.hephaestus.context.commands.egress.OutboundEgressSuppressedException;
import de.tum.cit.aet.hephaestus.context.connections.integrations.ProviderReply;
import java.time.Clock;
import java.time.Duration;
import org.springframework.http.HttpStatus;
import org.springframework.web.reactive.function.client.WebClientResponseException;

/** What a failed write of a performer means. */
public final class ToolRefusals {
    private static final Duration SHORTEST_WAIT = Duration.ofSeconds(1);
    private static final Duration HELD = Duration.ofMinutes(1);

    private ToolRefusals() {}

    /** A limit, a held write and a refusal of the request wrote nothing. After any other failure the write may exist. */
    public static Performed of(IntegrationKind tool, RuntimeException failure, Clock clock) {
        if (ProviderReply.causeOf(failure, OutboundEgressSuppressedException.class) != null)
            return new Performed.NotNow(HELD);
        var limited = ProviderReply.causeOf(failure, ProviderReply.ThrottleException.class);
        if (limited != null) {
            Duration wait = Duration.between(clock.instant(), limited.until());
            return new Performed.NotNow(wait.compareTo(SHORTEST_WAIT) > 0 ? wait : SHORTEST_WAIT);
        }
        var refused = ProviderReply.causeOf(failure, WebClientResponseException.class);
        if (refused != null
                && refused.getStatusCode().is4xxClientError()
                && refused.getStatusCode().value() != HttpStatus.REQUEST_TIMEOUT.value())
            return new Performed.Refused(tool.displayName() + " refused the action with the status "
                    + refused.getStatusCode().value() + ".");
        return new Performed.Unknown();
    }
}

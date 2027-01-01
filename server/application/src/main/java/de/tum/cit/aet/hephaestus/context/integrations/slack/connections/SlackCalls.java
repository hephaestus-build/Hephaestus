package de.tum.cit.aet.hephaestus.context.integrations.slack.connections;

import com.slack.api.methods.MethodsClient;
import com.slack.api.methods.SlackApiException;
import de.tum.cit.aet.hephaestus.context.connections.connection.ActiveConnections.MessageGrant;
import de.tum.cit.aet.hephaestus.context.connections.connection.ConnectionEndedException;
import de.tum.cit.aet.hephaestus.context.connections.connection.CredentialUnreadableException;
import de.tum.cit.aet.hephaestus.context.connections.contract.ConnectionPurpose;
import de.tum.cit.aet.hephaestus.context.connections.contract.RateLimitSnapshot;
import de.tum.cit.aet.hephaestus.context.connections.integrations.ItemParts.ImageRead;
import de.tum.cit.aet.hephaestus.context.connections.integrations.ProviderReply.ThrottleException;
import java.io.IOException;
import java.net.ProtocolException;
import java.time.Duration;
import java.util.Optional;
import java.util.function.BooleanSupplier;

/**
 * The calls of the Slack Web API for a connection. The caller names the connection and never gets its token. So a loop
 * over pages goes on after the token is replaced, and it ends when the connection ends, also when the workspace connects
 * Slack again.
 *
 * <p>Each call throws {@link ConnectionEndedException} when its connection ended or when its workspace may not be asked for
 * the purpose of the grant, and
 * {@link CredentialUnreadableException} for a token that no key reads. It never waits for a limit: a call to a method that
 * Slack limits for the team ends with {@link ThrottleException}, and until that time it does not leave.
 */
public interface SlackCalls {
    /** The deadline of one call: connecting, writing the request and reading the whole response. */
    Duration LONGEST_CALL = Duration.ofSeconds(10);

    /** Whether a call under this grant would find a token. */
    boolean isUsable(MessageGrant grant);

    ImageRead image(MessageGrant grant, String address, String type, long size);

    /**
     * A call to a method that only reads. An outage may repeat it, within {@link #LONGEST_CALL}. Any other method fails.
     * For {@link ConnectionPurpose#RESTORE_READBACK} nothing that Slack says about the token changes the connection.
     */
    <T> T read(MessageGrant grant, Call<T> call) throws SlackApiException, IOException;

    /**
     * A write, which leaves once. A post, an update and a delete of a message need {@link #sendAdmitted}; here they fail
     * with {@link NotAdmitted}.
     */
    <T> T send(MessageGrant grant, Call<T> call) throws SlackApiException, IOException;

    /**
     * One write that asks {@code admit} after the connection to Slack stands, immediately before the request leaves. A
     * refusal is {@link NotAdmitted}, and nothing left.
     */
    <T> T sendAdmitted(MessageGrant grant, BooleanSupplier admit, Call<T> call) throws SlackApiException, IOException;

    /** The latest wait that Slack asked this team for; empty if it never did. Slack tells no remaining count. */
    Optional<RateLimitSnapshot> latestLimit(String teamId);

    @FunctionalInterface
    interface Call<T> {
        /** @param methods the methods of the SDK for this one call. It holds no token, and a call that names one is refused */
        T on(MethodsClient methods) throws SlackApiException, IOException;
    }

    final class NotAdmitted extends ProtocolException {
        private static final long serialVersionUID = 1L;

        public NotAdmitted() {
            super("The write was not admitted at its send boundary");
        }
    }
}

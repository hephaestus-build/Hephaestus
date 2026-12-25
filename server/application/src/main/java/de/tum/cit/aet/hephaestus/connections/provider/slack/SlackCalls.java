package de.tum.cit.aet.hephaestus.connections.provider.slack;

import com.slack.api.methods.MethodsClient;
import com.slack.api.methods.SlackApiException;
import de.tum.cit.aet.hephaestus.connections.connection.ConnectionEndedException;
import de.tum.cit.aet.hephaestus.connections.connection.CredentialUnreadableException;
import de.tum.cit.aet.hephaestus.connections.provider.ConnectionPurpose;
import de.tum.cit.aet.hephaestus.connections.provider.ProviderReply.ThrottleException;
import de.tum.cit.aet.hephaestus.connections.provider.RateLimitSnapshot;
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
    boolean isUsable(Grant grant);

    /**
     * A call to a method that only reads. An outage may repeat it, within {@link #LONGEST_CALL}. Any other method fails.
     * For {@link ConnectionPurpose#RESTORE_READBACK} nothing that Slack says about the token changes the connection.
     */
    <T> T read(Grant grant, Call<T> call) throws SlackApiException, IOException;

    /**
     * A write, which leaves once. A post, an update and a delete of a message need {@link #sendAdmitted}; here they fail
     * with {@link NotAdmitted}.
     */
    <T> T send(Grant grant, Call<T> call) throws SlackApiException, IOException;

    /**
     * One write that asks {@code admit} after the connection to Slack stands, immediately before the request leaves. A
     * refusal is {@link NotAdmitted}, and nothing left.
     */
    <T> T sendAdmitted(Grant grant, BooleanSupplier admit, Call<T> call) throws SlackApiException, IOException;

    /** The latest wait that Slack asked this team for; empty if it never did. Slack tells no remaining count. */
    Optional<RateLimitSnapshot> latestLimit(String teamId);

    @FunctionalInterface
    interface Call<T> {
        /** @param methods the methods of the SDK for this one call. It holds no token, and a call that names one is refused */
        T on(MethodsClient methods) throws SlackApiException, IOException;
    }

    /** @param lifecycleGeneration changes when the connection ends and starts again, and not with a new token */
    record Grant(
            long workspaceId, long connectionId, String teamId, long lifecycleGeneration, ConnectionPurpose purpose) {
        public Grant(long workspaceId, long connectionId, String teamId, long lifecycleGeneration) {
            this(workspaceId, connectionId, teamId, lifecycleGeneration, ConnectionPurpose.WORK);
        }
    }

    /** @param userId the user ID of the app's bot, which Slack names as the author of its messages */
    record Bot(Grant connection, String userId) {}

    final class NotAdmitted extends ProtocolException {
        private static final long serialVersionUID = 1L;

        public NotAdmitted() {
            super("The write was not admitted at its send boundary");
        }
    }
}

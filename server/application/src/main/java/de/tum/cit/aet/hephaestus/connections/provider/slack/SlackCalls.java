package de.tum.cit.aet.hephaestus.connections.provider.slack;

import com.slack.api.methods.MethodsClient;
import com.slack.api.methods.SlackApiException;
import de.tum.cit.aet.hephaestus.connections.connection.CredentialUnreadableException;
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
 * <p>Each call throws {@link NotConnected} when its connection ended or holds no token or, for {@link Purpose#WORK},
 * when its workspace is not active, and
 * {@link CredentialUnreadableException} for a token that no key reads. It never waits for a limit: a call to a method that
 * Slack limits for the team ends with {@link ThrottleException}, and until that time it does not leave.
 */
public interface SlackCalls {
    /** The deadline of one call: connecting, writing the request and reading the whole response. */
    Duration LONGEST_CALL = Duration.ofSeconds(10);

    /** Whether a call under this grant would find a token. */
    boolean isUsable(Grant grant);

    /** A call to a method that only reads. An outage may repeat it, within {@link #LONGEST_CALL}. Any other method fails. */
    <T> T read(Grant grant, Call<T> call) throws SlackApiException, IOException;

    /** The same for a restore: neither the token nor what Slack says about it changes the state of the connection. */
    <T> T readForRestore(Grant grant, Call<T> call) throws SlackApiException, IOException;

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

    /**
     * Why a caller needs Slack. A workspace that is not active reaches Slack only for what a person is owed and for the
     * check after a restore. {@code InactiveWorkspaceSlackArchTest} lists the callers of these purposes.
     */
    enum Purpose {
        /** Everything else. It ends with the activity of the workspace. */
        WORK,
        /** Deletes the messages of the app that hold data of an erased person. */
        PERSON_ERASURE,
        /** Tells a person that their withdrawal of consent is stored. */
        CONSENT_WITHDRAWAL,
        /** Reads what Slack already holds, before anything is sent again after a restore. */
        RESTORE_READBACK
    }

    /** @param lifecycleGeneration changes when the connection ends and starts again, and not with a new token */
    record Grant(long workspaceId, long connectionId, String teamId, long lifecycleGeneration, Purpose purpose) {
        public Grant(long workspaceId, long connectionId, String teamId, long lifecycleGeneration) {
            this(workspaceId, connectionId, teamId, lifecycleGeneration, Purpose.WORK);
        }
    }

    /** @param userId the user ID of the app's bot, which Slack names as the author of its messages */
    record Bot(Grant connection, String userId) {}

    final class NotConnected extends RuntimeException {
        private static final long serialVersionUID = 1L;

        public NotConnected() {
            super("The Slack connection ended or holds no token, or its workspace is not active");
        }
    }

    final class NotAdmitted extends ProtocolException {
        private static final long serialVersionUID = 1L;

        public NotAdmitted() {
            super("The write was not admitted at its send boundary");
        }
    }
}

package de.tum.cit.aet.hephaestus.agentruns.run.call;

import de.tum.cit.aet.hephaestus.agentruns.catalog.LlmApiProtocol;
import java.util.UUID;

/**
 * The conversation that the server allows a run's claim to have with its model. The gateway forwards a request of such
 * a run only when it continues that conversation, and records each answer before it leaves.
 */
public interface CallTranscript {
    /** Whether the server holds the run's calls to a transcript. */
    boolean composes(long workspaceId, UUID runId);

    /** Whether a model request of the claim continues its conversation. */
    Check check(long workspaceId, UUID runId, int epoch, LlmApiProtocol protocol, byte[] body);

    /** Records the answer that the gateway serves to a forwarded request. */
    void served(long workspaceId, UUID runId, int epoch, LlmApiProtocol protocol, Forward forward, byte[] answer);

    /** What the gateway does with a model request. */
    sealed interface Check permits Forward, Replay, Refuse {}

    /**
     * Forward the request.
     *
     * @param conversation the digest of the conversation the request holds, which its answer's reply is linked to
     * @param destination the destination of the request's session
     */
    record Forward(String conversation, String destination) implements Check {}

    /**
     * Answer the request with the answer its conversation already got, which the composer did not receive: the gateway
     * recorded it before it left. A class, not a record: a record compares an array by identity.
     */
    final class Replay implements Check {
        private final byte[] answer;

        public Replay(byte[] answer) {
            this.answer = answer;
        }

        /** The recorded answer's bytes, exactly as the gateway served them. */
        public byte[] answer() {
            return answer.clone();
        }
    }

    /** @param reason a fixed reason, never content of the request */
    record Refuse(String reason) implements Check {}
}

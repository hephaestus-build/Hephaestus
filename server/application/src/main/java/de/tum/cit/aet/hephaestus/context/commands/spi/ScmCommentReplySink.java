package de.tum.cit.aet.hephaestus.context.commands.spi;

import de.tum.cit.aet.hephaestus.accounts.identities.spi.IntegrationKind;
import de.tum.cit.aet.hephaestus.context.connections.contract.ConnectionPurpose;
import de.tum.cit.aet.hephaestus.platform.egress.provider.SourceControlContract;
import java.io.Serial;
import org.jspecify.annotations.Nullable;

/** Reads and writes command answers on one source-control provider. */
@SourceControlContract
public interface ScmCommentReplySink {
    IntegrationKind kind();

    /**
     * Read every page. An incomplete read must throw, because returning absence permits another write.
     *
     * @param purpose {@link ConnectionPurpose#STARTED_WRITE} for the readback of an answer that may have left already
     * @throws ForeignAnswerException if only another account wrote the answer
     */
    Target read(
            long workspaceId,
            long connectionId,
            ConnectionPurpose purpose,
            String address,
            String command,
            String marker);

    /** The immutable provider destination and, if already posted, the id of our answer. */
    record Target(
            String subject,
            @Nullable String thread,
            boolean commandPresent,
            @Nullable String receipt) {}

    /**
     * Another account wrote the answer. It can be our own from before the token was replaced, so it is no receipt and no
     * proof of absence. No later read can change who wrote it.
     */
    final class ForeignAnswerException extends RuntimeException {
        @Serial
        private static final long serialVersionUID = 1L;

        public ForeignAnswerException() {
            super("foreign-marker");
        }
    }

    /**
     * Post the body, which ends with the marker, to the target that was read and return the provider's id. A missing
     * receipt is an unknown outcome.
     */
    String reply(long workspaceId, long connectionId, Target target, String body);
}

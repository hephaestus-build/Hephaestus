package de.tum.cit.aet.hephaestus.context.commands.scm.feedback;

import de.tum.cit.aet.hephaestus.accounts.identities.spi.IntegrationKind;
import de.tum.cit.aet.hephaestus.context.connections.connection.ActiveConnection;
import java.io.Serial;
import java.util.function.Consumer;
import org.jspecify.annotations.Nullable;

/** A provider's read-only enumeration of the native parts of a work item. */
public interface WorkMarkerReader {
    IntegrationKind kind();

    record Target(String repositoryPath, long repositoryId, int number, boolean mergeRequest) {}

    record NativePart(
            String nativeRef, @Nullable String threadRef, String body, boolean own, boolean draft, boolean onLine) {
        private static final String WORK_MARKER_PREFIX = "<!-- hephaestus:v1";

        public NativePart {
            if (!own && body.contains(WORK_MARKER_PREFIX)) throw new ReadFailure("foreign-marker:" + nativeRef);
        }

        public static NativePart fromProvider(
                String nativeRef,
                @Nullable String threadRef,
                String body,
                @Nullable Boolean own,
                boolean draft,
                boolean onLine) {
            if (own == null)
                throw new ReadFailure(
                        body.contains(WORK_MARKER_PREFIX) ? "author-unknown:" + nativeRef : "unknown-author");
            return new NativePart(nativeRef, threadRef, body, own, draft, onLine);
        }
    }

    /** Visits every native part or throws if the read cannot be completed. */
    void read(long workspaceId, ActiveConnection connection, Target target, Consumer<NativePart> consume);

    final class ReadFailure extends RuntimeException {
        @Serial
        private static final long serialVersionUID = 1L;

        private final String reason;

        public ReadFailure(String reason) {
            super(reason);
            this.reason = reason;
        }

        public String reason() {
            return reason;
        }
    }
}

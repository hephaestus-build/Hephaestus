package de.tum.cit.aet.hephaestus.integration.scm.spi;

import de.tum.cit.aet.hephaestus.integration.core.connection.ActiveScmConnections.ActiveScm;
import de.tum.cit.aet.hephaestus.integration.core.spi.IntegrationKind;
import java.io.Serial;
import java.util.function.Consumer;
import org.jspecify.annotations.Nullable;

/** A provider's read-only enumeration of the native parts of a work item. */
public interface WorkMarkerReader {
    IntegrationKind kind();

    record Target(String repositoryPath, long repositoryId, int number, boolean mergeRequest) {}

    record NativePart(
            String nativeRef, @Nullable String threadRef, String body, boolean own, boolean draft, boolean onLine) {}

    /** Visits every native part or throws if the read cannot be completed. */
    void read(ActiveScm credential, Target target, Consumer<NativePart> consume);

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

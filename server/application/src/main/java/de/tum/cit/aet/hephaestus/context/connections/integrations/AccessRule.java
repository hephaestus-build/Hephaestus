package de.tum.cit.aet.hephaestus.context.connections.integrations;

import java.util.Set;
import org.springframework.modulith.NamedInterface;

/** Native SQL over the item row. The database binds the workspace separately. */
@FunctionalInterface
@NamedInterface(name = "spi", propagate = false)
public interface AccessRule<P extends AccessRule.AccessParameters> {
    @NamedInterface(name = "integrations", propagate = false)
    record Reader(
            long workspaceId,
            long connectionId,
            long accountId,
            String origin,
            ConnectionVersion version,
            Set<String> subjects) {
        public Reader {
            subjects = Set.copyOf(subjects);
        }
    }

    @NamedInterface(name = "integrations", propagate = false)
    record Request(String purpose, Set<String> fields) {
        public Request {
            fields = Set.copyOf(fields);
        }
    }

    /** The integration binds this record to one constant SQL condition for all native reads. */
    @NamedInterface(name = "spi", propagate = false)
    interface AccessParameters {
        long workspaceId();

        long connectionId();
    }

    P decide(Reader reader, Request request);
}

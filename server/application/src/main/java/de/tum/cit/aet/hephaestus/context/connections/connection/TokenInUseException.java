package de.tum.cit.aet.hephaestus.context.connections.connection;

import de.tum.cit.aet.hephaestus.platform.persistence.errors.DataIntegrityViolationConstraints;
import java.io.Serial;
import org.jspecify.annotations.Nullable;
import org.springframework.dao.DataIntegrityViolationException;

/**
 * Another active connection already uses the token. Hephaestus renews such a token, which ends it for every other
 * holder. The message is written for the person who connects, and it does not say who the other holder is.
 */
public final class TokenInUseException extends ConnectionModeConflictException {
    static final String INDEX = "uq_connection_one_active_holder_per_token";

    @Serial
    private static final long serialVersionUID = 1L;

    /** @param cause the refusal of the database, or null if a check found the other holder before the write */
    TokenInUseException(@Nullable DataIntegrityViolationException cause) {
        super(
                "Another connection already uses this token. Create a separate token for this connection, then enter that one.",
                cause);
    }

    /** Whether the database refused the token because another connection took it at the same moment. */
    static boolean caused(DataIntegrityViolationException violation) {
        return DataIntegrityViolationConstraints.hasName(violation, INDEX);
    }
}

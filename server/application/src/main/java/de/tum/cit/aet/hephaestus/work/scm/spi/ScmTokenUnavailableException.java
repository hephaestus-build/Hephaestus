package de.tum.cit.aet.hephaestus.work.scm.spi;

import de.tum.cit.aet.hephaestus.platform.errors.TransientFailure;
import java.io.Serial;

/**
 * The provider gave no token now: it did not answer, or it limited us. This says nothing about the access of the
 * workspace, so the same work can be tried again. The cause tells how the provider failed.
 */
public class ScmTokenUnavailableException extends RuntimeException implements TransientFailure {
    @Serial
    private static final long serialVersionUID = 1L;

    public ScmTokenUnavailableException(Throwable cause) {
        super("The provider gave no access token now", cause);
    }
}

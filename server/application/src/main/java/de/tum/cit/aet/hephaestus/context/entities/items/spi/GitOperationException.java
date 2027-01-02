package de.tum.cit.aet.hephaestus.context.entities.items.spi;

import java.io.Serial;

public class GitOperationException extends RuntimeException {
    @Serial
    private static final long serialVersionUID = 1L;

    public GitOperationException(String message, Throwable cause) {
        super(message, cause);
    }
}

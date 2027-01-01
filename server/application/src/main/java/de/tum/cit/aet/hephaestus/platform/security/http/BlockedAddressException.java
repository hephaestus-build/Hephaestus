package de.tum.cit.aet.hephaestus.platform.security.http;

import java.io.Serial;

/**
 * The guard refused the address of a host, so no request went to it. It is no fault of the host. It is the cause of the
 * {@link java.net.UnknownHostException} that ends the lookup, and a host without an address has no such cause.
 */
public final class BlockedAddressException extends RuntimeException {
    @Serial
    private static final long serialVersionUID = 1L;

    BlockedAddressException(String message) {
        super(message);
    }
}
